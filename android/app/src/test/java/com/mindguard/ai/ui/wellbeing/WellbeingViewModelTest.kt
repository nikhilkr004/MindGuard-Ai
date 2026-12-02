package com.mindguard.ai.ui.wellbeing

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.mindguard.ai.data.model.AssessmentResult
import com.mindguard.ai.data.model.DailyCheckIn
import com.mindguard.ai.data.repository.AssessmentRepository
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.WellbeingRepositoryImpl
import com.mindguard.ai.utils.Resource
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WellbeingViewModelTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private val wellbeingRepository: WellbeingRepositoryImpl = mockk(relaxed = true)
    private val authRepository: AuthRepository = mockk(relaxed = true)
    private val assessmentRepository: AssessmentRepository = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testLoadsLatestAssessmentAndFlagsEmptyWellbeingAsSample() {
        every { authRepository.currentUserId } returns "user_1"
        val assessment = AssessmentResult(
            assessmentId = "ass_1",
            userId = "user_1",
            riskLevel = "HIGH",
            overallScore = 0.88f,
            categoryScores = mapOf("mood" to 0.7f, "anxiety" to 0.8f)
        )
        val checkIn = DailyCheckIn(userId = "user_1", moodRating = 2, stressRating = 4, sleepRating = 2)

        coEvery { assessmentRepository.getLatestAssessment("user_1") } returns Resource.Success(assessment)
        coEvery { wellbeingRepository.getLatestCheckIn("user_1") } returns Resource.Success(checkIn)
        coEvery { wellbeingRepository.getDigitalWellbeingHistory("user_1", 1) } returns Resource.Success(emptyList())
        coEvery { wellbeingRepository.getPersonalizedRecommendations(any(), any(), any()) } returns emptyList()

        val vm = WellbeingViewModel(wellbeingRepository, authRepository, assessmentRepository)
        testDispatcher.scheduler.advanceUntilIdle()

        assertNotNull(vm.latestAssessment.value)
        assertEquals("HIGH", vm.latestAssessment.value?.riskLevel)
        assertEquals(checkIn, vm.latestCheckIn.value)
        assertTrue(vm.digitalWellbeing.value?.isEstimatedSample == true)
        assertEquals(0L, vm.digitalWellbeing.value?.totalScreenMinutes)
    }
}
