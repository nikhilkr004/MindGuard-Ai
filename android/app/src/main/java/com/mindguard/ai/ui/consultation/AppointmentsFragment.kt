package com.mindguard.ai.ui.consultation

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.databinding.FragmentAppointmentsBinding
import com.mindguard.ai.utils.Resource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppointmentsFragment : Fragment() {

    private var _binding: FragmentAppointmentsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AppointmentsViewModel by viewModels {
        val container = (requireActivity().application as MindGuardApp).container
        AppointmentsViewModelFactory(
            container.appointmentRepository,
            container.authRepository,
            container.professionalRepository
        )
    }

    private lateinit var adapter: AppointmentsAdapter
    private var pendingRescheduleTarget: Appointment? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAppointmentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupRecyclerView()
        setupListeners()
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        viewModel.loadAppointments()
    }

    private fun setupRecyclerView() {
        val currentUid = (requireActivity().application as MindGuardApp).container.authRepository.currentUserId
        adapter = AppointmentsAdapter(
            currentUserId = currentUid,
            onJoinClicked = { appointment ->
                openConsultationRoom(appointment)
            },
            onAcceptClicked = { appointment ->
                viewModel.acceptAppointment(appointment)
            },
            onDeclineClicked = { appointment ->
                confirmAction(
                    title = "Decline Consultation Request",
                    message = "Decline ${appointment.userName}'s appointment request and release the time slot?",
                    positiveLabel = "Decline"
                ) {
                    viewModel.declineAppointment(appointment, "Declined by clinician")
                }
            },
            onRescheduleClicked = { appointment ->
                pendingRescheduleTarget = appointment
                viewModel.loadSlotsForReschedule(appointment.professionalId)
            },
            onCancelClicked = { appointment ->
                confirmAction(
                    title = "Cancel Appointment",
                    message = "Cancel this scheduled session? The slot will become available again.",
                    positiveLabel = "Cancel Session"
                ) {
                    viewModel.cancelAppointment(appointment, "Cancelled by participant")
                }
            },
            onViewHistoryDetailsClicked = { appointment ->
                val isDoc = viewModel.isDoctor.value == true
                val partner = if (isDoc) {
                    "Patient: ${appointment.userName.ifBlank { "Client" }}"
                } else {
                    appointment.professionalName.ifBlank { "Practitioner" }
                }
                val dialog = CallDetailsDialog(
                    doctorName = partner,
                    durationSeconds = appointment.callDurationSeconds,
                    consultationMode = appointment.mode.name,
                    summaryNotes = appointment.consultationSummary
                        ?: appointment.statusReason
                        ?: "Consultation session completed.",
                    concludedAtMillis = appointment.callEndedAt ?: appointment.updatedAt
                ) {}
                dialog.show(parentFragmentManager, CallDetailsDialog.TAG)
            }
        )
        binding.rvAppointments.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAppointments.adapter = adapter
    }

    private fun confirmAction(
        title: String,
        message: String,
        positiveLabel: String,
        onConfirm: () -> Unit
    ) {
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positiveLabel) { _, _ -> onConfirm() }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        binding.btnRefreshAppts.setOnClickListener {
            viewModel.loadAppointments()
        }

        binding.btnBookNew.setOnClickListener {
            findNavController().navigate(R.id.action_appointments_to_professionals)
        }

        binding.tabLayoutAppointments.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                updateListForTab(tab?.position ?: 0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(viewLifecycleOwner) { loading ->
            binding.progressAppointments.visibility = if (loading) View.VISIBLE else View.GONE
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { error ->
            if (!error.isNullOrBlank()) {
                Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show()
            }
        }

        viewModel.actionStatus.observe(viewLifecycleOwner) { status ->
            when (status) {
                is Resource.Success -> {
                    Toast.makeText(requireContext(), status.data, Toast.LENGTH_SHORT).show()
                    viewModel.clearActionStatus()
                    viewModel.loadAppointments()
                }
                is Resource.Error -> {
                    Toast.makeText(requireContext(), status.message, Toast.LENGTH_LONG).show()
                    viewModel.clearActionStatus()
                }
                else -> Unit
            }
        }

        viewModel.rescheduleSlots.observe(viewLifecycleOwner) { slotsRes ->
            val target = pendingRescheduleTarget ?: return@observe
            when (slotsRes) {
                is Resource.Success -> {
                    pendingRescheduleTarget = null
                    viewModel.clearRescheduleSlots()
                    val slots = slotsRes.data.filter { it.slotId != target.slotId }
                    if (slots.isEmpty()) {
                        Toast.makeText(
                            requireContext(),
                            "No other open slots are currently available for rescheduling.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@observe
                    }
                    val fmt = SimpleDateFormat("EEE, MMM d • hh:mm a", Locale.getDefault())
                    val labels = slots.map { fmt.format(Date(it.startTime)) }.toTypedArray()
                    AlertDialog.Builder(requireContext())
                        .setTitle("Select New Time Slot")
                        .setItems(labels) { _, which ->
                            viewModel.rescheduleAppointment(target, slots[which].slotId)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                is Resource.Error -> {
                    pendingRescheduleTarget = null
                    viewModel.clearRescheduleSlots()
                    Toast.makeText(requireContext(), slotsRes.message, Toast.LENGTH_LONG).show()
                }
                else -> Unit
            }
        }

        viewModel.upcoming.observe(viewLifecycleOwner) {
            val currentTab = binding.tabLayoutAppointments.selectedTabPosition
            if (currentTab == 0) {
                updateListForTab(0)
            }
        }

        viewModel.isDoctor.observe(viewLifecycleOwner) { isDoc ->
            binding.btnBookNew.visibility = if (isDoc) View.GONE else View.VISIBLE
            if (isDoc) {
                binding.tvApptsTitle.text = "Clinician Call Queue"
                binding.tvEmptySubtitle.text = "No scheduled or requested patient consultations right now."
            } else {
                binding.tvApptsTitle.text = "My Consultations"
                binding.tvEmptySubtitle.text = "You don't have any scheduled sessions yet. Book a session with a licensed psychologist or psychiatrist."
            }
        }

        viewModel.past.observe(viewLifecycleOwner) {
            val currentTab = binding.tabLayoutAppointments.selectedTabPosition
            if (currentTab == 1) {
                updateListForTab(1)
            }
        }
    }

    private fun updateListForTab(position: Int) {
        val list = if (position == 0) viewModel.upcoming.value.orEmpty() else viewModel.past.value.orEmpty()
        adapter.submitList(list)

        if (list.isEmpty()) {
            binding.layoutEmptyAppointments.visibility = View.VISIBLE
            binding.rvAppointments.visibility = View.GONE
            binding.tvEmptyTitle.text = if (position == 0) "No Upcoming Consultations" else "No Consultation History"
            if (position == 1) {
                binding.btnBookNew.visibility = View.GONE
            } else {
                binding.btnBookNew.visibility = if (viewModel.isDoctor.value == true) View.GONE else View.VISIBLE
            }
        } else {
            binding.layoutEmptyAppointments.visibility = View.GONE
            binding.rvAppointments.visibility = View.VISIBLE
        }
    }

    private fun openConsultationRoom(appointment: Appointment) {
        if (appointment.status != AppointmentStatus.CONFIRMED) {
            Toast.makeText(requireContext(), "Appointment must be confirmed before entering the room.", Toast.LENGTH_SHORT).show()
            return
        }
        val bundle = bundleOf(
            "appointmentId" to appointment.appointmentId,
            "professionalId" to appointment.professionalId,
            "professionalName" to appointment.professionalName,
            "professionalTitle" to appointment.professionalTitle,
            "userId" to appointment.userId,
            "userName" to appointment.userName,
            "mode" to appointment.mode.name,
            "scheduledTime" to appointment.scheduledTime
        )
        findNavController().navigate(R.id.action_appointments_to_consultationRoom, bundle)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
