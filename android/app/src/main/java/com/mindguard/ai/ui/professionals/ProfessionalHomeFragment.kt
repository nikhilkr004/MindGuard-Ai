package com.mindguard.ai.ui.professionals

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.databinding.FragmentProfessionalHomeBinding
import com.mindguard.ai.ui.auth.AuthViewModel
import com.mindguard.ai.ui.auth.AuthViewModelFactory
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ProfessionalHomeFragment : Fragment() {

    private var _binding: FragmentProfessionalHomeBinding? = null
    private val binding get() = _binding!!

    private val authViewModel: AuthViewModel by viewModels {
        AuthViewModelFactory((requireActivity().application as MindGuardApp).container.authRepository)
    }

    private var nextAppointment: Appointment? = null
    private var appointmentsObserverJob: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentProfessionalHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        enforceDoctorRoleAndLoad()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        loadDoctorProfile()
        observeDoctorAppointmentsRealtime()
    }

    private fun enforceDoctorRoleAndLoad() {
        authViewModel.checkCurrentUser { user ->
            if (!isAdded || _binding == null) return@checkCurrentUser
            if (user == null) {
                findNavController().navigate(R.id.loginFragment)
                return@checkCurrentUser
            }
            if (user.getUserRole() != UserRole.PROFESSIONAL) {
                findNavController().navigate(R.id.homeFragment)
                return@checkCurrentUser
            }
            binding.tvDoctorName.text = user.displayName.ifBlank { "Dr. Clinician" }
            loadDoctorProfile()
            observeDoctorAppointmentsRealtime()
        }
    }

    private fun loadDoctorProfile() {
        val appContainer = (requireActivity().application as MindGuardApp).container
        val uid = appContainer.authRepository.currentUserId.orEmpty()
        if (uid.isBlank()) return

        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = appContainer.professionalRepository.getProfessionalById(uid)) {
                is Resource.Success -> {
                    val prof = res.data
                    binding.tvDoctorName.text = prof.name.ifBlank { binding.tvDoctorName.text }
                    if (prof.isVerified) {
                        binding.tvVerifiedTitle.text = "Verified Mental Health Practitioner"
                        binding.ivVerifiedIcon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.success))
                        binding.tvLicenseNumber.text = "${prof.specialty} • ${prof.qualifications}"
                    } else {
                        binding.tvVerifiedTitle.text = "Credential Verification Pending"
                        binding.ivVerifiedIcon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.warning))
                        binding.tvLicenseNumber.text = "${prof.specialty} • Awaiting admin credential approval"
                    }
                }
                is Resource.Error -> {
                    binding.tvVerifiedTitle.text = "Clinician Profile Setup"
                    binding.tvLicenseNumber.text = "Complete your profile and working slots below"
                }
                else -> Unit
            }
        }
    }

    private fun observeDoctorAppointmentsRealtime() {
        val appContainer = (requireActivity().application as MindGuardApp).container
        val currentDoctorId = appContainer.authRepository.currentUserId.orEmpty()
        if (currentDoctorId.isBlank()) return

        appointmentsObserverJob?.cancel()
        appointmentsObserverJob = viewLifecycleOwner.lifecycleScope.launch {
            appContainer.appointmentRepository.getAppointmentsForProfessionalFlow(currentDoctorId)
                .catch { err ->
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            err.localizedMessage ?: "Failed to sync appointments",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .collectLatest { list ->
                    if (!isAdded || _binding == null) return@collectLatest
                    bindAppointmentsSummary(list)
                }
        }
    }

    private fun bindAppointmentsSummary(list: List<Appointment>) {
        val activeCount = list.count {
            it.status == AppointmentStatus.CONFIRMED || it.status == AppointmentStatus.PENDING
        }
        val pendingCount = list.count { it.status == AppointmentStatus.PENDING }
        val distinctPatients = list.filter {
            it.status == AppointmentStatus.CONFIRMED ||
                it.status == AppointmentStatus.PENDING ||
                it.status == AppointmentStatus.COMPLETED
        }.distinctBy { it.userId }.size

        binding.tvCountTodayCalls.text = activeCount.toString()
        binding.tvCountPatients.text = distinctPatients.toString()

        // Prioritize earliest PENDING request or earliest upcoming CONFIRMED session
        val prioritized = list
            .filter { it.status == AppointmentStatus.PENDING || it.status == AppointmentStatus.CONFIRMED }
            .sortedWith(
                compareBy<Appointment> { it.status != AppointmentStatus.PENDING }
                    .thenBy { it.scheduledTime }
            )
            .firstOrNull()

        if (prioritized != null) {
            nextAppointment = prioritized
            binding.cardNextPatient.visibility = View.VISIBLE
            binding.cardEmptyQueue.visibility = View.GONE

            val timeFmt = SimpleDateFormat("MMM d • hh:mm a", Locale.getDefault())
            val slotTime = if (prioritized.scheduledTime > 0) prioritized.scheduledTime else prioritized.createdAt
            binding.tvPatientTimeBadge.text = timeFmt.format(Date(slotTime))
            binding.tvPatientName.text = prioritized.userName.ifBlank { "Patient" }

            if (prioritized.status == AppointmentStatus.PENDING) {
                binding.tvUpcomingLabel.text = if (pendingCount > 1) {
                    "PENDING REQUEST ($pendingCount waiting)"
                } else {
                    "NEW APPOINTMENT REQUEST"
                }
                binding.tvPatientNotes.text = prioritized.notes?.ifBlank { null }
                    ?: "Patient requested ${prioritized.mode.name.lowercase()} consultation"
                binding.btnCallPatientNow.text = "Review & Accept in Queue"
                binding.btnCallPatientNow.setIconResource(R.drawable.ic_calendar)
            } else {
                binding.tvUpcomingLabel.text = "NEXT CONFIRMED CONSULTATION"
                binding.tvPatientNotes.text = prioritized.notes?.ifBlank { null }
                    ?: "${prioritized.mode.name} Teleconsultation"
                binding.btnCallPatientNow.text = "Enter Room & Call Patient"
                binding.btnCallPatientNow.setIconResource(R.drawable.ic_phone)
            }
        } else {
            nextAppointment = null
            binding.cardNextPatient.visibility = View.GONE
            binding.cardEmptyQueue.visibility = View.VISIBLE
        }
    }

    private fun setupListeners() {
        binding.btnCallPatientNow.setOnClickListener {
            val apt = nextAppointment
            if (apt != null && apt.status == AppointmentStatus.CONFIRMED) {
                val bundle = Bundle().apply {
                    putString("appointmentId", apt.appointmentId)
                    putString("professionalId", apt.professionalId)
                    putString("professionalName", apt.professionalName)
                    putString("professionalTitle", apt.professionalTitle)
                    putString("userId", apt.userId)
                    putString("userName", apt.userName)
                    putLong("scheduledTime", apt.scheduledTime)
                    putString("mode", apt.mode.name)
                }
                findNavController().navigate(R.id.action_professionalHome_to_consultationRoom, bundle)
            } else {
                findNavController().navigate(R.id.action_professionalHome_to_appointments)
            }
        }

        binding.btnAllAppointments.setOnClickListener {
            findNavController().navigate(R.id.action_professionalHome_to_appointments)
        }

        binding.btnManageSchedule.setOnClickListener {
            openScheduleManagerDialog()
        }

        binding.btnDoctorProfile.setOnClickListener {
            findNavController().navigate(R.id.action_professionalHome_to_profile)
        }

        binding.cardDoctorAvatar.setOnClickListener {
            findNavController().navigate(R.id.action_professionalHome_to_profile)
        }
    }

    private fun openScheduleManagerDialog() {
        val appContainer = (requireActivity().application as MindGuardApp).container
        val uid = appContainer.authRepository.currentUserId.orEmpty()
        if (uid.isBlank()) return

        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = appContainer.professionalRepository.getAllSlotsForProfessional(uid)) {
                is Resource.Success -> {
                    if (!isAdded) return@launch
                    val now = System.currentTimeMillis()
                    val upcomingSlots = res.data.filter { it.startTime > now }
                    val fmt = SimpleDateFormat("EEE, MMM d • hh:mm a", Locale.getDefault())
                    val labels = upcomingSlots.map { slot ->
                        val statusTag = if (slot.isBooked) " [BOOKED]" else " [Open - Tap to delete]"
                        "${fmt.format(Date(slot.startTime))}$statusTag"
                    }.toTypedArray()

                    val builder = AlertDialog.Builder(requireContext())
                        .setTitle("Working Hours & Availability Slots")
                        .setPositiveButton("Add New Slot (45m)") { _, _ ->
                            launchSlotDateTimePicker(uid)
                        }
                        .setNegativeButton("Close", null)

                    if (upcomingSlots.isEmpty()) {
                        builder.setMessage("You have no upcoming open slots yet. Add a time slot so patients can book appointments.")
                    } else {
                        builder.setItems(labels) { _, which ->
                            val selected = upcomingSlots[which]
                            if (selected.isBooked) {
                                Toast.makeText(
                                    requireContext(),
                                    "Cannot delete a booked slot; cancel the appointment in Consultations instead.",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                confirmDeleteSlot(selected.slotId, uid)
                            }
                        }
                    }
                    builder.show()
                }
                is Resource.Error -> {
                    if (isAdded) {
                        Toast.makeText(requireContext(), res.message, Toast.LENGTH_LONG).show()
                    }
                }
                else -> Unit
            }
        }
    }

    private fun launchSlotDateTimePicker(professionalId: String) {
        val cal = Calendar.getInstance().apply {
            add(Calendar.HOUR_OF_DAY, 1)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        DatePickerDialog(
            requireContext(),
            { _, year, month, dayOfMonth ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, dayOfMonth)

                TimePickerDialog(
                    requireContext(),
                    { _, hourOfDay, minute ->
                        cal.set(Calendar.HOUR_OF_DAY, hourOfDay)
                        cal.set(Calendar.MINUTE, minute)
                        val startTime = cal.timeInMillis
                        val endTime = startTime + 45 * 60 * 1000L
                        publishNewSlot(professionalId, startTime, endTime)
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    false
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.minDate = System.currentTimeMillis() - 1000L
        }.show()
    }

    private fun publishNewSlot(professionalId: String, startTime: Long, endTime: Long) {
        val appContainer = (requireActivity().application as MindGuardApp).container
        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = appContainer.professionalRepository.createAvailabilitySlot(professionalId, startTime, endTime)) {
                is Resource.Success -> {
                    Toast.makeText(requireContext(), "Availability slot published!", Toast.LENGTH_SHORT).show()
                    openScheduleManagerDialog()
                }
                is Resource.Error -> {
                    Toast.makeText(requireContext(), res.message, Toast.LENGTH_LONG).show()
                }
                else -> Unit
            }
        }
    }

    private fun confirmDeleteSlot(slotId: String, professionalId: String) {
        AlertDialog.Builder(requireContext())
            .setTitle("Remove Slot")
            .setMessage("Remove this open availability slot from your schedule?")
            .setPositiveButton("Remove") { _, _ ->
                val appContainer = (requireActivity().application as MindGuardApp).container
                viewLifecycleOwner.lifecycleScope.launch {
                    when (val res = appContainer.professionalRepository.deleteAvailabilitySlot(slotId, professionalId)) {
                        is Resource.Success -> {
                            Toast.makeText(requireContext(), "Slot removed", Toast.LENGTH_SHORT).show()
                            openScheduleManagerDialog()
                        }
                        is Resource.Error -> {
                            Toast.makeText(requireContext(), res.message, Toast.LENGTH_LONG).show()
                        }
                        else -> Unit
                    }
                }
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    override fun onDestroyView() {
        appointmentsObserverJob?.cancel()
        super.onDestroyView()
        _binding = null
    }
}
