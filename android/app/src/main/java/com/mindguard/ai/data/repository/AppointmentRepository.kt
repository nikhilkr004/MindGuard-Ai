package com.mindguard.ai.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.ConsultationSession
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

interface AppointmentRepository {
    suspend fun bookAppointment(
        professionalId: String,
        slotId: String,
        mode: ConsultationMode,
        notes: String? = null
    ): Resource<String>

    suspend fun acceptAppointment(appointmentId: String): Resource<Unit>

    suspend fun declineAppointment(
        appointmentId: String,
        reason: String? = null
    ): Resource<Unit>

    suspend fun cancelAppointment(
        appointmentId: String,
        reason: String? = null
    ): Resource<Unit>

    suspend fun rescheduleAppointment(
        appointmentId: String,
        newSlotId: String
    ): Resource<Unit>

    suspend fun completeAppointment(
        appointmentId: String,
        callStartedAt: Long?,
        callEndedAt: Long?,
        durationSeconds: Long,
        outcome: String,
        summaryNotes: String?
    ): Resource<Unit>

    suspend fun getAppointments(userId: String): Resource<List<Appointment>>
    suspend fun getAppointmentsForProfessional(professionalId: String): Resource<List<Appointment>>
    fun getAppointmentsFlow(userId: String): Flow<List<Appointment>>
    fun getAppointmentsForProfessionalFlow(professionalId: String): Flow<List<Appointment>>
}

class AppointmentRepositoryImpl(
    private val functions: com.google.firebase.functions.FirebaseFunctions? = null,
    firestoreInstance: FirebaseFirestore? = null,
    authInstance: FirebaseAuth? = null
) : AppointmentRepository {

    private val firestore: FirebaseFirestore by lazy {
        firestoreInstance ?: FirebaseFirestore.getInstance()
    }

    private val auth: FirebaseAuth by lazy {
        authInstance ?: FirebaseAuth.getInstance()
    }

    override suspend fun bookAppointment(
        professionalId: String,
        slotId: String,
        mode: ConsultationMode,
        notes: String?
    ): Resource<String> {
        val currentUid = auth.currentUser?.uid
            ?: return Resource.Error("User not authenticated. Please sign in again.")

        if (professionalId.isBlank() || slotId.isBlank()) {
            return Resource.Error("Please select a practitioner and time slot.")
        }
        if (professionalId == currentUid) {
            return Resource.Error("You cannot book an appointment with yourself.")
        }

        return try {
            // 1. Fetch patient name & practitioner details
            val userDoc = firestore.collection("users").document(currentUid).get().await()
            val patientName = userDoc.getString("displayName")?.ifBlank { "Patient" } ?: "Patient"

            val profDoc = firestore.collection("professionals").document(professionalId).get().await()
            if (!profDoc.exists()) {
                return Resource.Error("Selected practitioner no longer exists.")
            }
            val doctorName = profDoc.getString("name")?.ifBlank { "Dr. Clinician" } ?: "Dr. Clinician"
            val doctorTitle = profDoc.getString("title")?.ifBlank { "Licensed Psychologist" } ?: "Licensed Psychologist"

            // 2. Pre-check slot time and patient conflict / duplicate bookings
            val preSlotDoc = firestore.collection("availability").document(slotId).get().await()
            if (!preSlotDoc.exists()) {
                return Resource.Error("Selected slot is no longer available.")
            }
            val slotStart = preSlotDoc.getLong("startTime") ?: 0L
            val slotEnd = preSlotDoc.getLong("endTime") ?: (slotStart + 45 * 60 * 1000L)
            if (slotStart <= System.currentTimeMillis()) {
                return Resource.Error("This slot time has already passed. Please choose an upcoming slot.")
            }

            val existingSnap = firestore.collection("appointments")
                .whereEqualTo("userId", currentUid)
                .get()
                .await()
            val activeExisting = existingSnap.toObjects(Appointment::class.java)
                .filter { it.status == AppointmentStatus.PENDING || it.status == AppointmentStatus.CONFIRMED }

            if (activeExisting.any { it.slotId == slotId }) {
                return Resource.Error("You have already submitted a request for this slot.")
            }
            val hasTimeConflict = activeExisting.any { appt ->
                val existingEnd = if (appt.endTime > appt.scheduledTime) appt.endTime else appt.scheduledTime + 45 * 60 * 1000L
                slotStart < existingEnd && slotEnd > appt.scheduledTime
            }
            if (hasTimeConflict) {
                return Resource.Error("This time conflicts with an existing upcoming appointment.")
            }

            // 3. Atomic Firestore transaction to prevent double-booking races
            val appointmentId = "apt_${System.currentTimeMillis()}_${(1000..9999).random()}"
            val sessionId = "session_$appointmentId"
            val now = System.currentTimeMillis()

            val slotRef = firestore.collection("availability").document(slotId)
            val apptRef = firestore.collection("appointments").document(appointmentId)
            val sessionRef = firestore.collection("consultation_sessions").document(sessionId)

            firestore.runTransaction { transaction ->
                val slotSnapshot = transaction.get(slotRef)
                if (!slotSnapshot.exists()) {
                    throw IllegalStateException("Slot not found.")
                }
                val isBooked = slotSnapshot.getBoolean("isBooked") ?: false
                val slotStatus = slotSnapshot.getString("status") ?: "available"
                val ownerProfId = slotSnapshot.getString("professionalId").orEmpty()
                if (isBooked || slotStatus.equals("booked", ignoreCase = true)) {
                    throw IllegalStateException("This slot was just booked by another patient. Please select a different time.")
                }
                if (ownerProfId != professionalId) {
                    throw IllegalStateException("Slot does not belong to this practitioner.")
                }

                val txStart = slotSnapshot.getLong("startTime") ?: slotStart
                val txEnd = slotSnapshot.getLong("endTime") ?: slotEnd

                val appointment = Appointment(
                    appointmentId = appointmentId,
                    userId = currentUid,
                    userName = patientName,
                    professionalId = professionalId,
                    professionalName = doctorName,
                    professionalTitle = doctorTitle,
                    slotId = slotId,
                    scheduledTime = txStart,
                    endTime = txEnd,
                    mode = mode,
                    status = AppointmentStatus.PENDING,
                    notes = notes?.takeIf { it.isNotBlank() } ?: "Teleconsultation requested via MindGuard AI",
                    createdAt = now,
                    updatedAt = now
                )

                val session = ConsultationSession(
                    sessionId = sessionId,
                    appointmentId = appointmentId,
                    userId = currentUid,
                    userName = patientName,
                    professionalId = professionalId,
                    professionalName = doctorName,
                    professionalTitle = doctorTitle,
                    mode = mode,
                    status = "SCHEDULED",
                    callStatus = "IDLE",
                    zegoRoomId = "zego_room_$appointmentId",
                    callerId = professionalId,
                    callerName = doctorName,
                    receiverId = currentUid,
                    createdAt = now
                )

                transaction.update(
                    slotRef,
                    mapOf<String, Any?>(
                        "isBooked" to true,
                        "status" to "booked",
                        "bookedByUserId" to currentUid,
                        "appointmentId" to appointmentId
                    )
                )
                transaction.set(apptRef, appointment)
                transaction.set(sessionRef, session)
            }.await()

            Resource.Success(appointmentId)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to book appointment in database", e)
        }
    }

    override suspend fun acceptAppointment(appointmentId: String): Resource<Unit> {
        val currentUid = auth.currentUser?.uid
            ?: return Resource.Error("User not authenticated")

        return try {
            val apptRef = firestore.collection("appointments").document(appointmentId)
            firestore.runTransaction { transaction ->
                val doc = transaction.get(apptRef)
                if (!doc.exists()) throw IllegalStateException("Appointment not found")
                val appt = doc.toObject(Appointment::class.java)
                    ?: throw IllegalStateException("Invalid appointment record")
                if (appt.professionalId != currentUid) {
                    throw SecurityException("Only the assigned clinician can confirm this appointment")
                }
                if (appt.status != AppointmentStatus.PENDING) {
                    throw IllegalStateException("Appointment cannot be accepted from ${appt.status.name} state")
                }

                transaction.update(
                    apptRef,
                    mapOf<String, Any?>(
                        "status" to AppointmentStatus.CONFIRMED.name,
                        "statusReason" to "Confirmed by clinician",
                        "updatedAt" to System.currentTimeMillis()
                    )
                )
            }.await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to accept appointment", e)
        }
    }

    override suspend fun declineAppointment(appointmentId: String, reason: String?): Resource<Unit> {
        val currentUid = auth.currentUser?.uid
            ?: return Resource.Error("User not authenticated")

        return updateStatusAndReleaseSlot(
            appointmentId = appointmentId,
            actorUid = currentUid,
            requireClinician = true,
            targetStatus = AppointmentStatus.DECLINED,
            sessionStatus = "DECLINED",
            callOutcome = "DECLINED",
            reason = reason?.takeIf { it.isNotBlank() } ?: "Declined by clinician"
        )
    }

    override suspend fun cancelAppointment(appointmentId: String, reason: String?): Resource<Unit> {
        val currentUid = auth.currentUser?.uid
            ?: return Resource.Error("User not authenticated")

        return updateStatusAndReleaseSlot(
            appointmentId = appointmentId,
            actorUid = currentUid,
            requireClinician = false,
            targetStatus = AppointmentStatus.CANCELLED,
            sessionStatus = "CANCELLED",
            callOutcome = "CANCELLED",
            reason = reason?.takeIf { it.isNotBlank() } ?: "Cancelled by participant"
        )
    }

    private suspend fun updateStatusAndReleaseSlot(
        appointmentId: String,
        actorUid: String,
        requireClinician: Boolean,
        targetStatus: AppointmentStatus,
        sessionStatus: String,
        callOutcome: String,
        reason: String
    ): Resource<Unit> {
        return try {
            val apptRef = firestore.collection("appointments").document(appointmentId)
            val sessionRef = firestore.collection("consultation_sessions").document("session_$appointmentId")

            firestore.runTransaction { transaction ->
                val apptDoc = transaction.get(apptRef)
                if (!apptDoc.exists()) throw IllegalStateException("Appointment not found")
                val appt = apptDoc.toObject(Appointment::class.java)
                    ?: throw IllegalStateException("Invalid appointment record")

                val isParticipant = appt.userId == actorUid || appt.professionalId == actorUid
                if (!isParticipant || (requireClinician && appt.professionalId != actorUid)) {
                    throw SecurityException("Unauthorized to update this appointment")
                }
                if (appt.status == AppointmentStatus.COMPLETED || appt.status == AppointmentStatus.CANCELLED || appt.status == AppointmentStatus.DECLINED) {
                    throw IllegalStateException("Appointment is already ${appt.status.name.lowercase()}")
                }

                val slotDoc = if (appt.slotId.isNotBlank()) {
                    transaction.get(firestore.collection("availability").document(appt.slotId))
                } else null
                val sessionDoc = transaction.get(sessionRef)

                transaction.update(
                    apptRef,
                    mapOf<String, Any?>(
                        "status" to targetStatus.name,
                        "statusReason" to reason,
                        "callOutcome" to callOutcome,
                        "updatedAt" to System.currentTimeMillis()
                    )
                )

                if (slotDoc != null && slotDoc.exists()) {
                    transaction.update(
                        slotDoc.reference,
                        mapOf<String, Any?>(
                            "isBooked" to false,
                            "status" to "available",
                            "bookedByUserId" to null,
                            "appointmentId" to null
                        )
                    )
                }

                if (sessionDoc.exists()) {
                    transaction.update(
                        sessionRef,
                        mapOf<String, Any?>(
                            "status" to sessionStatus,
                            "callStatus" to "ENDED",
                            "callOutcome" to callOutcome,
                            "summaryNotes" to reason
                        )
                    )
                }
            }.await()

            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to update appointment status", e)
        }
    }

    override suspend fun rescheduleAppointment(appointmentId: String, newSlotId: String): Resource<Unit> {
        val currentUid = auth.currentUser?.uid
            ?: return Resource.Error("User not authenticated")
        if (newSlotId.isBlank()) return Resource.Error("Please select a new time slot")

        return try {
            val apptRef = firestore.collection("appointments").document(appointmentId)
            val newSlotRef = firestore.collection("availability").document(newSlotId)

            firestore.runTransaction { transaction ->
                val apptDoc = transaction.get(apptRef)
                if (!apptDoc.exists()) throw IllegalStateException("Appointment not found")
                val appt = apptDoc.toObject(Appointment::class.java)
                    ?: throw IllegalStateException("Invalid appointment record")

                val isDoctor = appt.professionalId == currentUid
                val isPatient = appt.userId == currentUid
                if (!isDoctor && !isPatient) {
                    throw SecurityException("Unauthorized to reschedule this appointment")
                }
                if (appt.status != AppointmentStatus.PENDING && appt.status != AppointmentStatus.CONFIRMED) {
                    throw IllegalStateException("Only pending or confirmed appointments can be rescheduled")
                }
                if (appt.slotId == newSlotId) {
                    throw IllegalStateException("Please pick a different slot to reschedule")
                }

                val newSlotDoc = transaction.get(newSlotRef)
                if (!newSlotDoc.exists()) throw IllegalStateException("Selected new slot not found")
                val newIsBooked = newSlotDoc.getBoolean("isBooked") ?: false
                val newOwnerProf = newSlotDoc.getString("professionalId").orEmpty()
                val newStart = newSlotDoc.getLong("startTime") ?: 0L
                val newEnd = newSlotDoc.getLong("endTime") ?: (newStart + 45 * 60 * 1000L)

                if (newOwnerProf != appt.professionalId) {
                    throw IllegalStateException("New slot does not belong to this practitioner")
                }
                if (newIsBooked) {
                    throw IllegalStateException("Selected new slot is no longer available")
                }
                if (newStart <= System.currentTimeMillis()) {
                    throw IllegalStateException("Cannot reschedule to a past time slot")
                }

                val oldSlotDoc = if (appt.slotId.isNotBlank()) {
                    transaction.get(firestore.collection("availability").document(appt.slotId))
                } else null

                if (oldSlotDoc != null && oldSlotDoc.exists()) {
                    transaction.update(
                        oldSlotDoc.reference,
                        mapOf<String, Any?>(
                            "isBooked" to false,
                            "status" to "available",
                            "bookedByUserId" to null,
                            "appointmentId" to null
                        )
                    )
                }

                transaction.update(
                    newSlotRef,
                    mapOf<String, Any?>(
                        "isBooked" to true,
                        "status" to "booked",
                        "bookedByUserId" to appt.userId,
                        "appointmentId" to appointmentId
                    )
                )

                val nextStatus = if (isDoctor) AppointmentStatus.CONFIRMED else AppointmentStatus.PENDING
                transaction.update(
                    apptRef,
                    mapOf<String, Any?>(
                        "slotId" to newSlotId,
                        "scheduledTime" to newStart,
                        "endTime" to newEnd,
                        "status" to nextStatus.name,
                        "statusReason" to if (isDoctor) "Rescheduled by clinician" else "Reschedule requested by patient",
                        "updatedAt" to System.currentTimeMillis()
                    )
                )
            }.await()

            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to reschedule appointment", e)
        }
    }

    override suspend fun completeAppointment(
        appointmentId: String,
        callStartedAt: Long?,
        callEndedAt: Long?,
        durationSeconds: Long,
        outcome: String,
        summaryNotes: String?
    ): Resource<Unit> {
        if (appointmentId.isBlank()) return Resource.Error("Missing appointmentId")
        return try {
            val updates = mutableMapOf<String, Any?>(
                "callOutcome" to outcome,
                "callEndedAt" to (callEndedAt ?: System.currentTimeMillis()),
                "callDurationSeconds" to durationSeconds,
                "updatedAt" to System.currentTimeMillis()
            )
            if (callStartedAt != null) {
                updates["callStartedAt"] = callStartedAt
            }
            if (!summaryNotes.isNullOrBlank()) {
                updates["consultationSummary"] = summaryNotes
            }
            if (outcome == "COMPLETED") {
                updates["status"] = AppointmentStatus.COMPLETED.name
            } else if (outcome == "DECLINED") {
                updates["status"] = AppointmentStatus.DECLINED.name
            }

            firestore.collection("appointments").document(appointmentId).update(updates).await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to update appointment outcome", e)
        }
    }

    override suspend fun getAppointments(userId: String): Resource<List<Appointment>> {
        if (userId.isBlank()) return Resource.Success(emptyList())
        return try {
            val snapshot = firestore.collection("appointments")
                .whereEqualTo("userId", userId)
                .get()
                .await()

            val appointments = snapshot.toObjects(Appointment::class.java)
                .sortedByDescending { it.scheduledTime }
            Resource.Success(appointments)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch appointments from database", e)
        }
    }

    override suspend fun getAppointmentsForProfessional(professionalId: String): Resource<List<Appointment>> {
        if (professionalId.isBlank()) return Resource.Success(emptyList())
        return try {
            val snapshot = firestore.collection("appointments")
                .whereEqualTo("professionalId", professionalId)
                .get()
                .await()

            val appointments = snapshot.toObjects(Appointment::class.java)
                .sortedByDescending { it.scheduledTime }
            Resource.Success(appointments)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to fetch clinician appointments from database", e)
        }
    }

    override fun getAppointmentsFlow(userId: String): Flow<List<Appointment>> = callbackFlow {
        if (userId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val listener = firestore.collection("appointments")
            .whereEqualTo("userId", userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val list = snapshot?.toObjects(Appointment::class.java)
                    ?.sortedByDescending { it.scheduledTime } ?: emptyList()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    override fun getAppointmentsForProfessionalFlow(professionalId: String): Flow<List<Appointment>> = callbackFlow {
        if (professionalId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val listener = firestore.collection("appointments")
            .whereEqualTo("professionalId", professionalId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val list = snapshot?.toObjects(Appointment::class.java)
                    ?.sortedByDescending { it.scheduledTime } ?: emptyList()
                trySend(list)
            }
        awaitClose { listener.remove() }
    }
}
