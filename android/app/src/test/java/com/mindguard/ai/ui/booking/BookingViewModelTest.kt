package com.mindguard.ai.ui.booking

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.repository.AppointmentRepository
import com.mindguard.ai.utils.Resource
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookingViewModelTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private val appointmentRepository: AppointmentRepository = mockk()
    private lateinit var viewModel: BookingViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModel = BookingViewModel(appointmentRepository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testEmptyIdsReturnsValidationError() {
        viewModel.bookAppointment("", "slot_1", ConsultationMode.VIDEO, null)
        val status = viewModel.bookingStatus.value
        assertTrue(status is Resource.Error)
    }

    @Test
    fun testRepositoryErrorIsSurfacedAndNotSwallowed() {
        coEvery {
            appointmentRepository.bookAppointment("prof_1", "slot_1", ConsultationMode.VIDEO, any())
        } returns Resource.Error("This slot was just booked by another patient.")

        viewModel.bookAppointment("prof_1", "slot_1", ConsultationMode.VIDEO, "Notes")
        testDispatcher.scheduler.advanceUntilIdle()

        val status = viewModel.bookingStatus.value
        assertTrue(status is Resource.Error)
        assertEquals("This slot was just booked by another patient.", (status as Resource.Error).message)
    }

    @Test
    fun testRepositorySuccessPropagatesRealAppointmentId() {
        coEvery {
            appointmentRepository.bookAppointment("prof_1", "slot_1", ConsultationMode.AUDIO, null)
        } returns Resource.Success("apt_real_123")

        viewModel.bookAppointment("prof_1", "slot_1", ConsultationMode.AUDIO, null)
        testDispatcher.scheduler.advanceUntilIdle()

        val status = viewModel.bookingStatus.value
        assertTrue(status is Resource.Success)
        assertEquals("apt_real_123", (status as Resource.Success).data)
    }
}
