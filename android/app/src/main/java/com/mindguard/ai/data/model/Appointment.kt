package com.mindguard.ai.data.model

enum class AppointmentStatus {
    PENDING,
    CONFIRMED,
    CANCELLED,
    DECLINED,
    COMPLETED
}

enum class ConsultationMode {
    VIDEO,
    AUDIO,
    CHAT
}

data class Appointment(
    val appointmentId: String = "",
    val userId: String = "",
    val userName: String = "",
    val professionalId: String = "",
    val professionalName: String = "",
    val professionalTitle: String = "",
    val slotId: String = "",
    val scheduledTime: Long = 0L,
    val endTime: Long = 0L,
    val mode: ConsultationMode = ConsultationMode.VIDEO,
    val status: AppointmentStatus = AppointmentStatus.PENDING,
    val notes: String? = null,
    val statusReason: String? = null,
    val callOutcome: String? = null,
    val callStartedAt: Long? = null,
    val callEndedAt: Long? = null,
    val callDurationSeconds: Long = 0L,
    val consultationSummary: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) : java.io.Serializable

enum class CallStatus {
    IDLE,
    CALLING,
    RINGING,
    CONNECTED,
    DECLINED,
    ENDED
}

data class ConsultationSession(
    val sessionId: String = "",
    val appointmentId: String = "",
    val userId: String = "",
    val userName: String = "",
    val professionalId: String = "",
    val professionalName: String = "",
    val professionalTitle: String = "",
    val mode: ConsultationMode = ConsultationMode.VIDEO,
    val status: String = "SCHEDULED",  // SCHEDULED, ACTIVE, ENDED, CANCELLED, DECLINED
    val callStatus: String = "IDLE",   // IDLE, CALLING, RINGING, CONNECTED, DECLINED, ENDED
    val callOutcome: String? = null,   // COMPLETED, DECLINED, MISSED, CANCELLED, FAILED
    val zegoRoomId: String? = null,
    val callerId: String? = null,
    val callerName: String? = null,
    val receiverId: String? = null,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val durationSeconds: Long = 0L,
    val summaryNotes: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val messageId: String = "",
    val sessionId: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isRead: Boolean = false
)

data class Recommendation(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val category: String = "General",
    val actionType: String = "NAVIGATE", // CALMING_ZONE, BREATHING, BOOKING, CHECK_IN
    val iconName: String = "ic_sparkle"
)
