package com.mindguard.ai.ui.consultation

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.Slot
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.data.repository.AppointmentRepository
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.ProfessionalRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppointmentsViewModel(
    private val appointmentRepository: AppointmentRepository,
    private val authRepository: AuthRepository,
    private val professionalRepository: ProfessionalRepository? = null
) : ViewModel() {

    private val _upcoming = MutableLiveData<List<Appointment>>(emptyList())
    val upcoming: LiveData<List<Appointment>> = _upcoming

    private val _past = MutableLiveData<List<Appointment>>(emptyList())
    val past: LiveData<List<Appointment>> = _past

    private val _isLoading = MutableLiveData<Boolean>(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _isDoctor = MutableLiveData<Boolean>(false)
    val isDoctor: LiveData<Boolean> = _isDoctor

    private val _errorMessage = MutableLiveData<String?>()
    val errorMessage: LiveData<String?> = _errorMessage

    private val _actionStatus = MutableLiveData<Resource<String>?>()
    val actionStatus: LiveData<Resource<String>?> = _actionStatus

    private val _rescheduleSlots = MutableLiveData<Resource<List<Slot>>?>()
    val rescheduleSlots: LiveData<Resource<List<Slot>>?> = _rescheduleSlots

    private var realtimeJob: Job? = null

    init {
        startRealtimeObservation()
    }

    fun startRealtimeObservation() {
        val uid = authRepository.currentUserId.orEmpty()
        if (uid.isBlank()) {
            _upcoming.value = emptyList()
            _past.value = emptyList()
            _errorMessage.value = "Please sign in to view appointments."
            return
        }

        realtimeJob?.cancel()
        _isLoading.value = true
        _errorMessage.value = null

        realtimeJob = viewModelScope.launch {
            val userProfile = authRepository.getCurrentUserProfile()
            val isDoc = if (userProfile is Resource.Success) {
                userProfile.data.getUserRole() == UserRole.PROFESSIONAL
            } else false
            _isDoctor.value = isDoc

            val flow = if (isDoc) {
                appointmentRepository.getAppointmentsForProfessionalFlow(uid)
            } else {
                appointmentRepository.getAppointmentsFlow(uid)
            }

            flow.catch { err ->
                _isLoading.value = false
                _errorMessage.value = err.localizedMessage ?: "Failed to sync appointments"
            }.collectLatest { list ->
                _isLoading.value = false
                _errorMessage.value = null
                partitionAppointments(list)
            }
        }
    }

    fun loadAppointments() {
        val uid = authRepository.currentUserId.orEmpty()
        if (uid.isBlank()) {
            _errorMessage.value = "Please sign in to view appointments."
            return
        }
        _isLoading.value = true
        _errorMessage.value = null

        viewModelScope.launch {
            val userProfile = authRepository.getCurrentUserProfile()
            val isDoc = if (userProfile is Resource.Success) {
                userProfile.data.getUserRole() == UserRole.PROFESSIONAL
            } else false
            _isDoctor.value = isDoc

            val result = if (isDoc) {
                appointmentRepository.getAppointmentsForProfessional(uid)
            } else {
                appointmentRepository.getAppointments(uid)
            }
            _isLoading.value = false

            when (result) {
                is Resource.Success -> {
                    _errorMessage.value = null
                    partitionAppointments(result.data)
                }
                is Resource.Error -> {
                    _errorMessage.value = result.message
                }
                is Resource.Loading -> Unit
            }
        }
    }

    private fun partitionAppointments(list: List<Appointment>) {
        _upcoming.value = list
            .filter { it.status == AppointmentStatus.CONFIRMED || it.status == AppointmentStatus.PENDING }
            .sortedBy { it.scheduledTime }
        _past.value = list
            .filter {
                it.status == AppointmentStatus.COMPLETED ||
                    it.status == AppointmentStatus.CANCELLED ||
                    it.status == AppointmentStatus.DECLINED
            }
            .sortedByDescending { it.callEndedAt ?: it.updatedAt }
    }

    fun acceptAppointment(appointment: Appointment) {
        viewModelScope.launch {
            _actionStatus.value = Resource.Loading
            when (val res = appointmentRepository.acceptAppointment(appointment.appointmentId)) {
                is Resource.Success -> _actionStatus.value = Resource.Success("Appointment confirmed")
                is Resource.Error -> _actionStatus.value = Resource.Error(res.message)
                is Resource.Loading -> Unit
            }
        }
    }

    fun declineAppointment(appointment: Appointment, reason: String? = null) {
        viewModelScope.launch {
            _actionStatus.value = Resource.Loading
            when (val res = appointmentRepository.declineAppointment(appointment.appointmentId, reason)) {
                is Resource.Success -> _actionStatus.value = Resource.Success("Appointment request declined")
                is Resource.Error -> _actionStatus.value = Resource.Error(res.message)
                is Resource.Loading -> Unit
            }
        }
    }

    fun cancelAppointment(appointment: Appointment, reason: String? = null) {
        viewModelScope.launch {
            _actionStatus.value = Resource.Loading
            when (val res = appointmentRepository.cancelAppointment(appointment.appointmentId, reason)) {
                is Resource.Success -> _actionStatus.value = Resource.Success("Appointment cancelled")
                is Resource.Error -> _actionStatus.value = Resource.Error(res.message)
                is Resource.Loading -> Unit
            }
        }
    }

    fun loadSlotsForReschedule(professionalId: String) {
        val repo = professionalRepository ?: run {
            _rescheduleSlots.value = Resource.Error("Schedule repository unavailable")
            return
        }
        viewModelScope.launch {
            _rescheduleSlots.value = Resource.Loading
            _rescheduleSlots.value = repo.getAvailableSlots(professionalId)
        }
    }

    fun rescheduleAppointment(appointment: Appointment, newSlotId: String) {
        viewModelScope.launch {
            _actionStatus.value = Resource.Loading
            when (val res = appointmentRepository.rescheduleAppointment(appointment.appointmentId, newSlotId)) {
                is Resource.Success -> _actionStatus.value = Resource.Success("Appointment rescheduled")
                is Resource.Error -> _actionStatus.value = Resource.Error(res.message)
                is Resource.Loading -> Unit
            }
        }
    }

    fun clearActionStatus() {
        _actionStatus.value = null
    }

    fun clearRescheduleSlots() {
        _rescheduleSlots.value = null
    }
}

class AppointmentsViewModelFactory(
    private val appointmentRepository: AppointmentRepository,
    private val authRepository: AuthRepository,
    private val professionalRepository: ProfessionalRepository? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return AppointmentsViewModel(appointmentRepository, authRepository, professionalRepository) as T
    }
}
