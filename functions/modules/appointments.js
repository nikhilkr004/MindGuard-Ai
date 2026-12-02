const functions = require("firebase-functions");
const admin = require("firebase-admin");

const db = admin.firestore();

/**
 * Creates an appointment atomically to avoid race conditions and double-booking.
 */
exports.createAppointment = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "User must be authenticated.");
  }

  const { professionalId, slotId, consultationType, mode, notes } = data;
  const effectiveMode = (mode || consultationType || "VIDEO").toUpperCase();
  const userId = context.auth.uid;

  if (!professionalId || !slotId) {
    throw new functions.https.HttpsError("invalid-argument", "Missing required appointment parameters.");
  }
  if (professionalId === userId) {
    throw new functions.https.HttpsError("invalid-argument", "Cannot book an appointment with yourself.");
  }

  const slotRef = db.collection("availability").doc(slotId);
  const appointmentId = `apt_${Date.now()}_${Math.floor(1000 + Math.random() * 9000)}`;
  const appointmentRef = db.collection("appointments").doc(appointmentId);
  const sessionId = `session_${appointmentId}`;
  const sessionRef = db.collection("consultation_sessions").doc(sessionId);

  const [userDoc, profDoc] = await Promise.all([
    db.collection("users").document(userId).get(),
    db.collection("professionals").document(professionalId).get(),
  ]);

  const patientName = (userDoc.exists && userDoc.data().displayName) || "Patient";
  const doctorName = (profDoc.exists && profDoc.data().name) || "Dr. Clinician";
  const doctorTitle = (profDoc.exists && profDoc.data().title) || "Licensed Psychologist";

  return await db.runTransaction(async (transaction) => {
    const slotDoc = await transaction.get(slotRef);

    if (!slotDoc.exists || slotDoc.data().isBooked === true || slotDoc.data().status === "booked") {
      throw new functions.https.HttpsError("failed-precondition", "This slot is no longer available.");
    }

    if (slotDoc.data().professionalId !== professionalId) {
      throw new functions.https.HttpsError("invalid-argument", "Slot does not belong to the specified professional.");
    }

    const nowMs = Date.now();
    const startTime = slotDoc.data().startTime;
    const endTime = slotDoc.data().endTime || (startTime + 45 * 60 * 1000);

    // Reserve slot
    transaction.update(slotRef, {
      isBooked: true,
      status: "booked",
      bookedByUserId: userId,
      appointmentId: appointmentId,
      updatedAt: nowMs,
    });

    // Create appointment document aligned with Android Appointment.kt
    transaction.set(appointmentRef, {
      appointmentId: appointmentId,
      userId: userId,
      userName: patientName,
      professionalId: professionalId,
      professionalName: doctorName,
      professionalTitle: doctorTitle,
      slotId: slotId,
      scheduledTime: startTime,
      endTime: endTime,
      mode: effectiveMode,
      status: "PENDING",
      notes: notes || "Teleconsultation requested via MindGuard AI",
      createdAt: nowMs,
      updatedAt: nowMs,
    });

    transaction.set(sessionRef, {
      sessionId: sessionId,
      appointmentId: appointmentId,
      userId: userId,
      userName: patientName,
      professionalId: professionalId,
      professionalName: doctorName,
      professionalTitle: doctorTitle,
      mode: effectiveMode,
      status: "SCHEDULED",
      callStatus: "IDLE",
      zegoRoomId: `zego_room_${appointmentId}`,
      callerId: professionalId,
      callerName: doctorName,
      receiverId: userId,
      createdAt: nowMs,
    });

    return {
      appointmentId: appointmentId,
      status: "PENDING",
    };
  });
});

/**
 * Cancels an existing appointment and reopens the availability slot.
 */
exports.cancelAppointment = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "User must be authenticated.");
  }

  const { appointmentId, reason } = data;
  const userId = context.auth.uid;

  const apptRef = db.collection("appointments").doc(appointmentId);
  const sessionRef = db.collection("consultation_sessions").doc(`session_${appointmentId}`);

  return await db.runTransaction(async (transaction) => {
    const apptDoc = await transaction.get(apptRef);
    if (!apptDoc.exists) {
      throw new functions.https.HttpsError("not-found", "Appointment not found.");
    }

    const apptData = apptDoc.data();
    if (apptData.userId !== userId && apptData.professionalId !== userId) {
      throw new functions.https.HttpsError("permission-denied", "Unauthorized to cancel this appointment.");
    }

    const nowMs = Date.now();
    const cancelReason = reason || "Cancelled by participant";

    transaction.update(apptRef, {
      status: "CANCELLED",
      statusReason: cancelReason,
      callOutcome: "CANCELLED",
      updatedAt: nowMs,
    });

    if (apptData.slotId) {
      const slotRef = db.collection("availability").doc(apptData.slotId);
      transaction.update(slotRef, {
        isBooked: false,
        status: "available",
        bookedByUserId: null,
        appointmentId: null,
        updatedAt: nowMs,
      });
    }

    const sessionDoc = await transaction.get(sessionRef);
    if (sessionDoc.exists) {
      transaction.update(sessionRef, {
        status: "CANCELLED",
        callStatus: "ENDED",
        callOutcome: "CANCELLED",
        summaryNotes: cancelReason,
      });
    }

    return { success: true, status: "CANCELLED" };
  });
});

/**
 * Reschedules an appointment to a new slot atomically.
 */
exports.rescheduleAppointment = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "User must be authenticated.");
  }

  const { appointmentId, newSlotId } = data;
  const userId = context.auth.uid;

  const apptRef = db.collection("appointments").doc(appointmentId);
  const newSlotRef = db.collection("availability").doc(newSlotId);

  return await db.runTransaction(async (transaction) => {
    const apptDoc = await transaction.get(apptRef);
    if (!apptDoc.exists) {
      throw new functions.https.HttpsError("not-found", "Appointment not found.");
    }

    const apptData = apptDoc.data();
    if (apptData.userId !== userId && apptData.professionalId !== userId) {
      throw new functions.https.HttpsError("permission-denied", "Unauthorized to reschedule this appointment.");
    }

    const newSlotDoc = await transaction.get(newSlotRef);
    if (!newSlotDoc.exists || newSlotDoc.data().isBooked === true || newSlotDoc.data().status === "booked") {
      throw new functions.https.HttpsError("failed-precondition", "New slot is unavailable.");
    }

    const nowMs = Date.now();

    if (apptData.slotId) {
      const oldSlotRef = db.collection("availability").doc(apptData.slotId);
      transaction.update(oldSlotRef, {
        isBooked: false,
        status: "available",
        bookedByUserId: null,
        appointmentId: null,
        updatedAt: nowMs,
      });
    }

    transaction.update(newSlotRef, {
      isBooked: true,
      status: "booked",
      bookedByUserId: apptData.userId,
      appointmentId: appointmentId,
      updatedAt: nowMs,
    });

    const nextStatus = userId === apptData.professionalId ? "CONFIRMED" : "PENDING";
    transaction.update(apptRef, {
      slotId: newSlotId,
      scheduledTime: newSlotDoc.data().startTime,
      endTime: newSlotDoc.data().endTime || (newSlotDoc.data().startTime + 45 * 60 * 1000),
      status: nextStatus,
      updatedAt: nowMs,
    });

    return { success: true, status: nextStatus };
  });
});

exports.onAppointmentCreated = functions.firestore
  .document("appointments/{appointmentId}")
  .onCreate(async () => null);

exports.onAppointmentUpdated = functions.firestore
  .document("appointments/{appointmentId}")
  .onUpdate(async () => null);
