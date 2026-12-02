package com.mindguard.ai.ui.wellbeing

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.AssessmentResult
import com.mindguard.ai.data.model.DailyCheckIn
import com.mindguard.ai.data.model.DigitalWellbeingMetric
import com.mindguard.ai.data.model.Recommendation
import com.mindguard.ai.data.repository.AssessmentRepository
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.WellbeingRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.launch

class WellbeingViewModel(
    private val wellbeingRepository: WellbeingRepository,
    private val authRepository: AuthRepository,
    private val assessmentRepository: AssessmentRepository? = null
) : ViewModel() {

    private val _saveCheckInStatus = MutableLiveData<Resource<Unit>>()
    val saveCheckInStatus: LiveData<Resource<Unit>> = _saveCheckInStatus

    private val _latestAssessment = MutableLiveData<AssessmentResult?>()
    val latestAssessment: LiveData<AssessmentResult?> = _latestAssessment

    private val _latestCheckIn = MutableLiveData<DailyCheckIn?>()
    val latestCheckIn: LiveData<DailyCheckIn?> = _latestCheckIn

    private val _checkInHistory = MutableLiveData<List<DailyCheckIn>>()
    val checkInHistory: LiveData<List<DailyCheckIn>> = _checkInHistory

    private val _digitalWellbeing = MutableLiveData<DigitalWellbeingMetric?>()
    val digitalWellbeing: LiveData<DigitalWellbeingMetric?> = _digitalWellbeing

    private val _recommendations = MutableLiveData<List<Recommendation>>()
    val recommendations: LiveData<List<Recommendation>> = _recommendations

    private val _isLoading = MutableLiveData<Boolean>()
    val isLoading: LiveData<Boolean> = _isLoading

    init {
        loadLatestData()
    }

    fun loadLatestData() {
        val userId = authRepository.currentUserId ?: return
        viewModelScope.launch {
            _isLoading.value = true

            // Fetch latest assessment screening result
            if (assessmentRepository != null) {
                when (val assessRes = assessmentRepository.getLatestAssessment(userId)) {
                    is Resource.Success -> {
                        _latestAssessment.value = assessRes.data
                    }
                    else -> {
                        _latestAssessment.value = null
                    }
                }
            }

            // Fetch latest check-in
            when (val checkInRes = wellbeingRepository.getLatestCheckIn(userId)) {
                is Resource.Success -> {
                    _latestCheckIn.value = checkInRes.data
                }
                else -> {
                    _latestCheckIn.value = null
                }
            }

            // Fetch digital wellbeing history
            when (val dwRes = wellbeingRepository.getDigitalWellbeingHistory(userId, 1)) {
                is Resource.Success -> {
                    val latest = dwRes.data.firstOrNull() ?: unrecordedDigitalWellbeing(userId)
                    _digitalWellbeing.value = latest
                }
                else -> {
                    _digitalWellbeing.value = unrecordedDigitalWellbeing(userId)
                }
            }

            // Generate personalized recommendations
            val screenMins = _digitalWellbeing.value?.totalScreenMinutes ?: 0L
            val recs = wellbeingRepository.getPersonalizedRecommendations(
                latestCheckIn = _latestCheckIn.value,
                latestScreenTimeMinutes = screenMins,
                latestAssessment = _latestAssessment.value
            )
            _recommendations.value = recs

            _isLoading.value = false
        }
    }

    fun syncDeviceDigitalWellbeing(
        totalScreenMinutes: Long,
        longestSessionMinutes: Long,
        lateNightMinutes: Long,
        unlocksCount: Int,
        categoryBreakdown: Map<String, Long>
    ) {
        val userId = authRepository.currentUserId ?: return
        val metric = DigitalWellbeingMetric(
            userId = userId,
            totalScreenMinutes = totalScreenMinutes,
            lateNightMinutes = lateNightMinutes,
            longestSessionMinutes = longestSessionMinutes,
            unlocksCount = unlocksCount,
            appCategoryBreakdown = categoryBreakdown,
            isEstimatedSample = false,
            timestamp = System.currentTimeMillis()
        )
        _digitalWellbeing.value = metric
        viewModelScope.launch {
            wellbeingRepository.saveDigitalWellbeing(metric)
            _recommendations.value = wellbeingRepository.getPersonalizedRecommendations(
                latestCheckIn = _latestCheckIn.value,
                latestScreenTimeMinutes = totalScreenMinutes,
                latestAssessment = _latestAssessment.value
            )
        }
    }

    fun saveCheckIn(mood: Int, energy: Int, stress: Int, sleep: Int, notes: String?) {
        val userId = authRepository.currentUserId
        if (userId == null) {
            _saveCheckInStatus.value = Resource.Error("User not authenticated")
            return
        }

        viewModelScope.launch {
            _saveCheckInStatus.value = Resource.Loading
            val checkIn = DailyCheckIn(
                userId = userId,
                moodRating = mood,
                energyRating = energy,
                stressRating = stress,
                sleepRating = sleep,
                notes = notes?.takeIf { it.isNotBlank() },
                timestamp = System.currentTimeMillis()
            )

            val result = wellbeingRepository.saveDailyCheckIn(checkIn)
            if (result is Resource.Success) {
                _latestCheckIn.value = checkIn
                // Refresh recommendations
                val screenMins = _digitalWellbeing.value?.totalScreenMinutes ?: 240L
                _recommendations.value = wellbeingRepository.getPersonalizedRecommendations(checkIn, screenMins)
            }
            _saveCheckInStatus.value = result
        }
    }

    private fun unrecordedDigitalWellbeing(userId: String): DigitalWellbeingMetric {
        return DigitalWellbeingMetric(
            userId = userId,
            totalScreenMinutes = 0L,
            lateNightMinutes = 0L,
            longestSessionMinutes = 0L,
            unlocksCount = 0,
            appCategoryBreakdown = emptyMap(),
            isEstimatedSample = true,
            timestamp = System.currentTimeMillis()
        )
    }
}
