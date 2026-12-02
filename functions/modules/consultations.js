const functions = require("firebase-functions");
const admin = require("firebase-admin");

const db = admin.firestore();

/**
 * Initializes or returns an authorized ZegoCloud consultation session for a confirmed appointment.
 */
exports.createConsultationSession = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "User must be authenticated.");
  }

  const { appointmentId } = data;
  const userId = context.auth.uid;

  if (!appointmentId) {
    throw new functions.https.HttpsError("invalid-argument", "Missing appointmentId.");
  }

  const apptDoc = await db.collection("appointments").doc(appointmentId).get();
  if (!apptDoc.exists) {
    throw new functions.https.HttpsError("not-found", "Appointment record not found.");
  }

  const apptData = apptDoc.data();
  if (apptData.userId !== userId && apptData.professionalId !== userId) {
    throw new functions.https.HttpsError("permission-denied", "Unauthorized access to this session.");
  }

  const sessionId = `session_${appointmentId}`;
  const zegoRoomId = `zego_room_${appointmentId}`;
  const sessionRef = db.collection("consultation_sessions").doc(sessionId);
  const sessionDoc = await sessionRef.get();

  if (!sessionDoc.exists) {
    await sessionRef.set({
      sessionId: sessionId,
      appointmentId: appointmentId,
      userId: apptData.userId,
      userName: apptData.userName || "Patient",
      professionalId: apptData.professionalId,
      professionalName: apptData.professionalName || "Clinician",
      professionalTitle: apptData.professionalTitle || "Licensed Specialist",
      mode: apptData.mode || "VIDEO",
      status: "SCHEDULED",
      callStatus: "IDLE",
      zegoRoomId: zegoRoomId,
      createdAt: Date.now(),
    });
  }

  return {
    sessionId: sessionId,
    zegoRoomId: zegoRoomId,
    mode: apptData.mode || "VIDEO",
    status: sessionDoc.exists ? sessionDoc.data().status : "SCHEDULED",
  };
});
