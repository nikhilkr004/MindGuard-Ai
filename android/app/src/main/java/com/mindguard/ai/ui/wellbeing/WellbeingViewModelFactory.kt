package com.mindguard.ai.ui.wellbeing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.mindguard.ai.data.repository.AssessmentRepository
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.WellbeingRepository

class WellbeingViewModelFactory(
    private val wellbeingRepository: WellbeingRepository,
    private val authRepository: AuthRepository,
    private val assessmentRepository: AssessmentRepository? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(WellbeingViewModel::class.java)) {
            return WellbeingViewModel(wellbeingRepository, authRepository, assessmentRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
