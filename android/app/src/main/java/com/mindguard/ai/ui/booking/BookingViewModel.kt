package com.mindguard.ai.ui.booking

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.repository.AppointmentRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.launch

class BookingViewModel(
    private val appointmentRepository: AppointmentRepository
) : ViewModel() {

    private val _bookingStatus = MutableLiveData<Resource<String>>()
    val bookingStatus: LiveData<Resource<String>> = _bookingStatus

    fun bookAppointment(
        professionalId: String,
        slotId: String,
        mode: ConsultationMode,
        notes: String?
    ) {
        if (professionalId.isBlank() || slotId.isBlank()) {
            _bookingStatus.value = Resource.Error("Missing practitioner or time slot selection")
            return
        }

        viewModelScope.launch {
            _bookingStatus.value = Resource.Loading
            val result = appointmentRepository.bookAppointment(professionalId, slotId, mode, notes)
            _bookingStatus.value = result
        }
    }
}
