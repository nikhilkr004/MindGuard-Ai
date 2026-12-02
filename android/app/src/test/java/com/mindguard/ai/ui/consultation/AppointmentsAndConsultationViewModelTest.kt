package com.mindguard.ai.ui.consultation

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.ConsultationSession
import com.mindguard.ai.data.model.User
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.data.repository.AppointmentRepository
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.ConsultationRepository
import com.mindguard.ai.utils.Resource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentsAndConsultationViewModelTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()
    private val appointmentRepository: AppointmentRepository = mockk(relaxed = true)
    private val consultationRepository: ConsultationRepository = mockk(relaxed = true)
    private val authRepository: AuthRepository = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testDoctorQueuePartitionsUpcomingAndPastFromRealtimeFlow() {
        val doctorUser = User(uid = "doc_1", displayName = "Dr. A", role = UserRole.PROFESSIONAL.name)
        every { authRepository.currentUserId } returns "doc_1"
        coEvery { authRepository.getCurrentUserProfile() } returns Resource.Success(doctorUser)

        val pending = Appointment(appointmentId = "a1", userId = "pat_1", professionalId = "doc_1", status = AppointmentStatus.PENDING, scheduledTime = 100L)
        val confirmed = Appointment(appointmentId = "a2", userId = "pat_2", professionalId = "doc_1", status = AppointmentStatus.CONFIRMED, scheduledTime = 200L)
        val completed = Appointment(appointmentId = "a3", userId = "pat_1", professionalId = "doc_1", status = AppointmentStatus.COMPLETED, callDurationSeconds = 120L)
        val declined = Appointment(appointmentId = "a4", userId = "pat_3", professionalId = "doc_1", status = AppointmentStatus.DECLINED)

        every { appointmentRepository.getAppointmentsForProfessionalFlow("doc_1") } returns flowOf(
            listOf(pending, confirmed, completed, declined)
        )

        val vm = AppointmentsViewModel(appointmentRepository, authRepository)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.isDoctor.value == true)
        assertEquals(2, vm.upcoming.value?.size)
        assertEquals(2, vm.past.value?.size)
    }

    @Test
    fun testUnauthorizedUserRejectedInConsultationViewModel() {
        every { authRepository.currentUserId } returns "intruder_999"
        coEvery { authRepository.getCurrentUserProfile() } returns Resource.Success(User(uid = "intruder_999"))
        every { consultationRepository.getSessionFlow("session_apt_1") } returns flowOf(null)

        val vm = ConsultationViewModel(consultationRepository, authRepository, "apt_1")
        vm.initSession(Appointment(appointmentId = "apt_1", userId = "pat_1", professionalId = "doc_1"))
        testDispatcher.scheduler.advanceUntilIdle()

        assertNotNull(vm.unauthorizedError.value)
    }

    @Test
    fun testDoctorInitiatingCallTargetsPatientWithCanonicalRoom() {
        val docUser = User(uid = "doc_1", displayName = "Dr. Sharma", role = UserRole.PROFESSIONAL.name)
        val session = ConsultationSession(
            sessionId = "session_apt_42",
            appointmentId = "apt_42",
            userId = "pat_1",
            userName = "Alex",
            professionalId = "doc_1",
            professionalName = "Dr. Sharma",
            zegoRoomId = "zego_room_apt_42"
        )
        every { authRepository.currentUserId } returns "doc_1"
        coEvery { authRepository.getCurrentUserProfile() } returns Resource.Success(docUser)
        every { consultationRepository.getSessionFlow("session_apt_42") } returns flowOf(session)
        coEvery { consultationRepository.initiateCall(any(), any(), any(), any(), any(), any()) } returns Resource.Success(Unit)

        val vm = ConsultationViewModel(consultationRepository, authRepository, "apt_42")
        testDispatcher.scheduler.advanceUntilIdle()

        vm.startCall(ConsultationMode.VIDEO)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) {
            consultationRepository.initiateCall(
                sessionId = "session_apt_42",
                callerId = "doc_1",
                callerName = "Dr. Sharma",
                receiverId = "pat_1",
                zegoRoomId = "zego_room_apt_42",
                mode = ConsultationMode.VIDEO
            )
        }
        assertNull(vm.callError.value)
        assertNotNull(vm.navigateToCall.value)
    }
}
