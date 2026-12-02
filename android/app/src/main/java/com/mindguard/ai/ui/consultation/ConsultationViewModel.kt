package com.mindguard.ai.ui.consultation

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.ConsultationSession
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.ConsultationRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ConsultationViewModel(
    private val consultationRepository: ConsultationRepository,
    private val authRepository: AuthRepository,
    val appointmentId: String
) : ViewModel() {

    val sessionId = "session_$appointmentId"

    private val _session = MutableLiveData<ConsultationSession?>()
    val session: LiveData<ConsultationSession?> = _session

    private val _isDoctor = MutableLiveData<Boolean>(false)
    val isDoctor: LiveData<Boolean> = _isDoctor

    private val _incomingCall = MutableLiveData<ConsultationSession?>()
    val incomingCall: LiveData<ConsultationSession?> = _incomingCall

    private val _navigateToCall = MutableLiveData<ConsultationSession?>()
    val navigateToCall: LiveData<ConsultationSession?> = _navigateToCall

    private val _callError = MutableLiveData<String?>()
    val callError: LiveData<String?> = _callError

    private val _unauthorizedError = MutableLiveData<String?>()
    val unauthorizedError: LiveData<String?> = _unauthorizedError

    init {
        checkUserRole()
        observeSession()
    }

    private fun checkUserRole() {
        viewModelScope.launch {
            val userProfile = authRepository.getCurrentUserProfile()
            if (userProfile is Resource.Success) {
                _isDoctor.value = userProfile.data.role.equals(UserRole.PROFESSIONAL.name, ignoreCase = true)
            }
        }
    }

    fun initSession(appointment: Appointment) {
        val currentUid = authRepository.currentUserId.orEmpty()
        if (currentUid.isBlank() ||
            (currentUid != appointment.userId && currentUid != appointment.professionalId)
        ) {
            _unauthorizedError.value = "You are not authorized to access this consultation room."
            return
        }

        viewModelScope.launch {
            when (val result = consultationRepository.getOrCreateSessionForAppointment(appointment)) {
                is Resource.Success -> _session.value = result.data
                is Resource.Error -> _callError.value = result.message
                is Resource.Loading -> Unit
            }
        }
    }

    private fun observeSession() {
        viewModelScope.launch {
            consultationRepository.getSessionFlow(sessionId)
                .catch { err ->
                    _callError.value = err.localizedMessage ?: "Failed to sync consultation room"
                }
                .collectLatest { updatedSession ->
                    if (updatedSession != null) {
                        val currentUid = authRepository.currentUserId.orEmpty()
                        val isAuthorized = currentUid.isNotBlank() &&
                            (updatedSession.userId == currentUid || updatedSession.professionalId == currentUid)
                        if (!isAuthorized) {
                            _unauthorizedError.value = "Unauthorized consultation session access."
                            return@collectLatest
                        }

                        _session.value = updatedSession

                        val isIncomingForMe = updatedSession.callStatus == "CALLING" &&
                            updatedSession.callerId != currentUid &&
                            (updatedSession.receiverId == currentUid ||
                                updatedSession.userId == currentUid ||
                                updatedSession.professionalId == currentUid)

                        if (isIncomingForMe) {
                            _incomingCall.value = updatedSession
                        } else if (updatedSession.callStatus == "CONNECTED" && updatedSession.callerId == currentUid) {
                            _navigateToCall.value = updatedSession
                        }
                    }
                }
        }
    }

    fun startCall(mode: ConsultationMode) {
        viewModelScope.launch {
            var current = _session.value
            if (current == null) {
                val fetched = consultationRepository.getConsultationSession(sessionId)
                if (fetched is Resource.Success) {
                    current = fetched.data
                    _session.value = current
                }
            }

            if (current == null) {
                _callError.value = "Consultation session is not initialized yet."
                return@launch
            }
            if (current.status == "CANCELLED" || current.status == "DECLINED") {
                _callError.value = "Cannot join a ${current.status.lowercase()} consultation."
                return@launch
            }

            val currentUid = authRepository.currentUserId.orEmpty()
            if (currentUid != current.userId && currentUid != current.professionalId) {
                _unauthorizedError.value = "Unauthorized to place calls in this session."
                return@launch
            }

            val userProfile = (authRepository.getCurrentUserProfile() as? Resource.Success)?.data
            val isDoc = currentUid == current.professionalId ||
                userProfile?.role.equals(UserRole.PROFESSIONAL.name, ignoreCase = true)

            val receiverId = if (isDoc) current.userId else current.professionalId
            if (receiverId.isBlank()) {
                _callError.value = "Recipient account ID is missing for this session."
                return@launch
            }

            val callerName = userProfile?.displayName?.ifBlank { null }
                ?: if (isDoc) current.professionalName.ifBlank { "Doctor" }
                else current.userName.ifBlank { "Patient" }

            val canonicalZegoRoom = current.zegoRoomId?.ifBlank { null }
                ?: "zego_room_${appointmentId.removePrefix("session_")}"

            val initResult = consultationRepository.initiateCall(
                sessionId = sessionId,
                callerId = currentUid,
                callerName = callerName,
                receiverId = receiverId,
                zegoRoomId = canonicalZegoRoom,
                mode = mode
            )

            if (initResult is Resource.Error) {
                _callError.value = initResult.message
                return@launch
            }

            _navigateToCall.value = current.copy(
                callStatus = "CALLING",
                mode = mode,
                zegoRoomId = canonicalZegoRoom
            )
        }
    }

    fun acceptCall(callSession: ConsultationSession) {
        viewModelScope.launch {
            consultationRepository.acceptCall(callSession.sessionId)
            _incomingCall.value = null
            _navigateToCall.value = callSession.copy(callStatus = "CONNECTED")
        }
    }

    fun declineCall(callSession: ConsultationSession) {
        viewModelScope.launch {
            consultationRepository.declineCall(callSession.sessionId, "Declined by recipient")
            _incomingCall.value = null
        }
    }

    fun onCallNavigated() {
        _navigateToCall.value = null
    }

    fun clearCallError() {
        _callError.value = null
    }
}

class ConsultationViewModelFactory(
    private val consultationRepository: ConsultationRepository,
    private val authRepository: AuthRepository,
    private val appointmentId: String
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return ConsultationViewModel(consultationRepository, authRepository, appointmentId) as T
    }
}
