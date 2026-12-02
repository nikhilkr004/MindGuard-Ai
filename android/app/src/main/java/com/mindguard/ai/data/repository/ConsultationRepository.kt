package com.mindguard.ai.data.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.ChatMessage
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.ConsultationSession
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID

interface ConsultationRepository {
    fun getMessagesFlow(sessionId: String): Flow<List<ChatMessage>>
    suspend fun sendMessage(sessionId: String, senderId: String, senderName: String, text: String): Resource<Unit>
    suspend fun getConsultationSession(sessionId: String): Resource<ConsultationSession>
    suspend fun getOrCreateSessionForAppointment(appointment: Appointment): Resource<ConsultationSession>
    fun getSessionFlow(sessionId: String): Flow<ConsultationSession?>
    fun observeIncomingCalls(userId: String): Flow<ConsultationSession?>
    suspend fun initiateCall(
        sessionId: String,
        callerId: String,
        callerName: String,
        receiverId: String,
        zegoRoomId: String,
        mode: ConsultationMode
    ): Resource<Unit>
    suspend fun acceptCall(sessionId: String): Resource<Unit>
    suspend fun declineCall(sessionId: String, reason: String? = null): Resource<Unit>
    suspend fun endCall(
        sessionId: String,
        durationSeconds: Long,
        summaryNotes: String? = null,
        startedAtMillis: Long? = null,
        endedAtMillis: Long = System.currentTimeMillis(),
        outcome: String = "COMPLETED"
    ): Resource<Unit>
    suspend fun startConsultation(sessionId: String, zegoRoomId: String? = null): Resource<Unit>
    suspend fun endConsultation(sessionId: String): Resource<Unit>
}

class ConsultationRepositoryImpl(
    firestoreInstance: FirebaseFirestore? = null
) : ConsultationRepository {

    private val firestore: FirebaseFirestore by lazy {
        firestoreInstance ?: FirebaseFirestore.getInstance()
    }

    override fun getMessagesFlow(sessionId: String): Flow<List<ChatMessage>> = callbackFlow {
        if (sessionId.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val listener = firestore.collection("consultation_sessions")
            .document(sessionId)
            .collection("messages")
            .orderBy("timestamp", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val messages = snapshot?.toObjects(ChatMessage::class.java) ?: emptyList()
                trySend(messages)
            }
        awaitClose { listener.remove() }
    }

    override suspend fun sendMessage(
        sessionId: String,
        senderId: String,
        senderName: String,
        text: String
    ): Resource<Unit> {
        if (sessionId.isBlank() || senderId.isBlank() || text.isBlank()) {
            return Resource.Error("Message cannot be empty")
        }
        return try {
            val messageId = UUID.randomUUID().toString()
            val message = ChatMessage(
                messageId = messageId,
                sessionId = sessionId,
                senderId = senderId,
                senderName = senderName,
                text = text,
                timestamp = System.currentTimeMillis()
            )
            firestore.collection("consultation_sessions")
                .document(sessionId)
                .collection("messages")
                .document(messageId)
                .set(message)
                .await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to send message", e)
        }
    }

    override suspend fun getConsultationSession(sessionId: String): Resource<ConsultationSession> {
        if (sessionId.isBlank()) return Resource.Error("Invalid session identifier")
        return try {
            val doc = firestore.collection("consultation_sessions").document(sessionId).get().await()
            val session = doc.toObject(ConsultationSession::class.java)
                ?: return Resource.Error("Session not found")
            Resource.Success(session)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to retrieve consultation session", e)
        }
    }

    override suspend fun getOrCreateSessionForAppointment(appointment: Appointment): Resource<ConsultationSession> {
        if (appointment.appointmentId.isBlank()) {
            return Resource.Error("Invalid appointment identifier")
        }
        return try {
            val sessionId = "session_${appointment.appointmentId}"
            val docRef = firestore.collection("consultation_sessions").document(sessionId)
            val doc = docRef.get().await()

            if (doc.exists()) {
                val existing = doc.toObject(ConsultationSession::class.java)
                if (existing != null) return Resource.Success(existing)
            }

            val canonicalRoom = "zego_room_${appointment.appointmentId}"
            val newSession = ConsultationSession(
                sessionId = sessionId,
                appointmentId = appointment.appointmentId,
                userId = appointment.userId,
                userName = appointment.userName.ifBlank { "Patient" },
                professionalId = appointment.professionalId,
                professionalName = appointment.professionalName.ifBlank { "Practitioner" },
                professionalTitle = appointment.professionalTitle.ifBlank { "Clinical Specialist" },
                mode = appointment.mode,
                status = "SCHEDULED",
                callStatus = "IDLE",
                zegoRoomId = canonicalRoom,
                createdAt = System.currentTimeMillis()
            )
            docRef.set(newSession).await()
            Resource.Success(newSession)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Unable to initialize consultation session", e)
        }
    }

    override fun getSessionFlow(sessionId: String): Flow<ConsultationSession?> = callbackFlow {
        if (sessionId.isBlank()) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val listener = firestore.collection("consultation_sessions")
            .document(sessionId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val session = snapshot?.toObject(ConsultationSession::class.java)
                trySend(session)
            }
        awaitClose { listener.remove() }
    }

    /**
     * Scopes Firestore queries strictly to sessions where [userId] is the patient (`userId`)
     * or clinician (`professionalId`), satisfying least-privilege Firestore security rules.
     */
    override fun observeIncomingCalls(userId: String): Flow<ConsultationSession?> = callbackFlow {
        if (userId.isBlank()) {
            trySend(null)
            close()
            return@callbackFlow
        }

        var patientSideCalls: List<ConsultationSession> = emptyList()
        var doctorSideCalls: List<ConsultationSession> = emptyList()

        fun emitFirstIncoming() {
            val combined = patientSideCalls + doctorSideCalls
            val incomingCall = combined.firstOrNull { session ->
                session.callStatus == "CALLING" &&
                    session.callerId != userId &&
                    (session.receiverId == userId || session.userId == userId || session.professionalId == userId)
            }
            trySend(incomingCall)
        }

        val patientListener = firestore.collection("consultation_sessions")
            .whereEqualTo("userId", userId)
            .whereEqualTo("callStatus", "CALLING")
            .addSnapshotListener { snapshot, error ->
                if (error == null) {
                    patientSideCalls = snapshot?.toObjects(ConsultationSession::class.java).orEmpty()
                    emitFirstIncoming()
                }
            }

        val doctorListener = firestore.collection("consultation_sessions")
            .whereEqualTo("professionalId", userId)
            .whereEqualTo("callStatus", "CALLING")
            .addSnapshotListener { snapshot, error ->
                if (error == null) {
                    doctorSideCalls = snapshot?.toObjects(ConsultationSession::class.java).orEmpty()
                    emitFirstIncoming()
                }
            }

        awaitClose {
            patientListener.remove()
            doctorListener.remove()
        }
    }

    override suspend fun initiateCall(
        sessionId: String,
        callerId: String,
        callerName: String,
        receiverId: String,
        zegoRoomId: String,
        mode: ConsultationMode
    ): Resource<Unit> {
        if (sessionId.isBlank() || callerId.isBlank() || receiverId.isBlank()) {
            return Resource.Error("Missing caller or recipient details for call")
        }
        return try {
            firestore.collection("consultation_sessions").document(sessionId).set(
                mapOf<String, Any>(
                    "sessionId" to sessionId,
                    "status" to "ACTIVE",
                    "callStatus" to "CALLING",
                    "callerId" to callerId,
                    "callerName" to callerName,
                    "receiverId" to receiverId,
                    "zegoRoomId" to zegoRoomId,
                    "mode" to mode.name,
                    "startedAt" to System.currentTimeMillis()
                ),
                SetOptions.merge()
            ).await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to initiate consultation call", e)
        }
    }

    override suspend fun acceptCall(sessionId: String): Resource<Unit> {
        return try {
            firestore.collection("consultation_sessions").document(sessionId).set(
                mapOf<String, Any>(
                    "callStatus" to "CONNECTED",
                    "startedAt" to System.currentTimeMillis()
                ),
                SetOptions.merge()
            ).await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to accept call", e)
        }
    }

    override suspend fun declineCall(sessionId: String, reason: String?): Resource<Unit> {
        return try {
            val declineReason = reason?.takeIf { it.isNotBlank() } ?: "Call declined by recipient"
            firestore.collection("consultation_sessions").document(sessionId).set(
                mapOf<String, Any>(
                    "status" to "ENDED",
                    "callStatus" to "DECLINED",
                    "callOutcome" to "DECLINED",
                    "endedAt" to System.currentTimeMillis(),
                    "summaryNotes" to declineReason
                ),
                SetOptions.merge()
            ).await()

            val appointmentId = sessionId.removePrefix("session_")
            if (appointmentId.isNotBlank()) {
                try {
                    firestore.collection("appointments").document(appointmentId).update(
                        mapOf<String, Any?>(
                            "callOutcome" to "DECLINED",
                            "statusReason" to declineReason,
                            "updatedAt" to System.currentTimeMillis()
                        )
                    ).await()
                } catch (_: Exception) {}
            }
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to decline call", e)
        }
    }

    override suspend fun endCall(
        sessionId: String,
        durationSeconds: Long,
        summaryNotes: String?,
        startedAtMillis: Long?,
        endedAtMillis: Long,
        outcome: String
    ): Resource<Unit> {
        return try {
            val safeOutcome = outcome.ifBlank { "COMPLETED" }
            val sessionUpdates = mutableMapOf<String, Any?>(
                "status" to if (safeOutcome == "COMPLETED") "ENDED" else "SCHEDULED",
                "callStatus" to "ENDED",
                "callOutcome" to safeOutcome,
                "endedAt" to endedAtMillis,
                "durationSeconds" to durationSeconds,
                "summaryNotes" to summaryNotes
            )
            if (startedAtMillis != null) {
                sessionUpdates["startedAt"] = startedAtMillis
            }

            firestore.collection("consultation_sessions").document(sessionId)
                .set(sessionUpdates, SetOptions.merge())
                .await()

            val appointmentId = sessionId.removePrefix("session_")
            if (appointmentId.isNotBlank()) {
                val apptUpdates = mutableMapOf<String, Any?>(
                    "callOutcome" to safeOutcome,
                    "callEndedAt" to endedAtMillis,
                    "callDurationSeconds" to durationSeconds,
                    "updatedAt" to endedAtMillis
                )
                if (startedAtMillis != null) {
                    apptUpdates["callStartedAt"] = startedAtMillis
                }
                if (!summaryNotes.isNullOrBlank()) {
                    apptUpdates["consultationSummary"] = summaryNotes
                }
                if (safeOutcome == "COMPLETED") {
                    apptUpdates["status"] = AppointmentStatus.COMPLETED.name
                }
                try {
                    firestore.collection("appointments").document(appointmentId).update(apptUpdates).await()
                } catch (_: Exception) {}
            }

            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to record end of call", e)
        }
    }

    override suspend fun startConsultation(sessionId: String, zegoRoomId: String?): Resource<Unit> {
        return try {
            firestore.collection("consultation_sessions").document(sessionId).set(
                mapOf<String, Any>(
                    "status" to "ACTIVE",
                    "startedAt" to System.currentTimeMillis(),
                    "zegoRoomId" to (zegoRoomId ?: "zego_room_$sessionId")
                ),
                SetOptions.merge()
            ).await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to start consultation session", e)
        }
    }

    override suspend fun endConsultation(sessionId: String): Resource<Unit> {
        return try {
            firestore.collection("consultation_sessions").document(sessionId).set(
                mapOf<String, Any>(
                    "status" to "ENDED",
                    "endedAt" to System.currentTimeMillis()
                ),
                SetOptions.merge()
            ).await()
            Resource.Success(Unit)
        } catch (e: Exception) {
            Resource.Error(e.localizedMessage ?: "Failed to end consultation session", e)
        }
    }
}
