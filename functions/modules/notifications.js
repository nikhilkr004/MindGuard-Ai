const functions = require("firebase-functions");
const admin = require("firebase-admin");

const db = admin.firestore();

/**
 * Scheduled cron to check for upcoming confirmed appointments and dispatch FCM reminders.
 */
exports.sendAppointmentReminder = functions.pubsub
  .schedule("every 15 minutes")
  .onRun(async () => {
    const nowMs = Date.now();
    const futureWindowMs = nowMs + 30 * 60 * 1000;

    const snapshot = await db
      .collection("appointments")
      .where("status", "==", "CONFIRMED")
      .where("scheduledTime", ">=", nowMs)
      .where("scheduledTime", "<=", futureWindowMs)
      .get();

    if (snapshot.empty) {
      return null;
    }

    const promises = [];
    snapshot.forEach((doc) => {
      const appt = doc.data();
      const modeLabel = (appt.mode || "VIDEO").toLowerCase();
      const payload = {
        notification: {
          title: "Upcoming MindGuard Consultation",
          body: `Your ${modeLabel} consultation with ${appt.professionalName || "your clinician"} starts soon.`,
        },
        data: {
          appointmentId: doc.id,
          type: "APPOINTMENT_REMINDER",
        },
      };
      promises.push(admin.messaging().sendToTopic(`user_${appt.userId}`, payload));
    });

    await Promise.all(promises);
    return null;
  });
