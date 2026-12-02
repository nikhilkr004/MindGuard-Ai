package com.mindguard.ai.ui.consultation

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.databinding.FragmentConsultationRoomBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConsultationRoomFragment : Fragment() {

    private var _binding: FragmentConsultationRoomBinding? = null
    private val binding get() = _binding!!

    private val appointmentId by lazy { arguments?.getString("appointmentId").orEmpty() }
    private val professionalId by lazy { arguments?.getString("professionalId").orEmpty() }
    private val professionalName by lazy { arguments?.getString("professionalName") ?: "Doctor" }
    private val professionalTitle by lazy { arguments?.getString("professionalTitle") ?: "Licensed Specialist" }
    private val patientUserId by lazy { arguments?.getString("userId").orEmpty() }
    private val patientUserName by lazy { arguments?.getString("userName").orEmpty() }
    private val scheduledTime by lazy { arguments?.getLong("scheduledTime") ?: System.currentTimeMillis() }
    private val consultationModeStr by lazy { arguments?.getString("mode") ?: "VIDEO" }

    private val viewModel: ConsultationViewModel by viewModels {
        val container = (requireActivity().application as MindGuardApp).container
        ConsultationViewModelFactory(container.consultationRepository, container.authRepository, appointmentId)
    }

    private var activeIncomingDialog: IncomingCallDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentConsultationRoomBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val currentUid = (requireActivity().application as MindGuardApp).container.authRepository.currentUserId.orEmpty()
        if (currentUid.isBlank() || (currentUid != patientUserId && currentUid != professionalId)) {
            Toast.makeText(requireContext(), "Unauthorized access to consultation room.", Toast.LENGTH_LONG).show()
            findNavController().navigateUp()
            return
        }

        bindHeaderData()
        setupListeners()
        observeViewModel()

        val modeEnum = try {
            ConsultationMode.valueOf(consultationModeStr)
        } catch (_: Exception) {
            ConsultationMode.VIDEO
        }

        val appt = Appointment(
            appointmentId = appointmentId,
            professionalId = professionalId,
            professionalName = professionalName,
            professionalTitle = professionalTitle,
            userId = patientUserId,
            userName = patientUserName,
            scheduledTime = scheduledTime,
            mode = modeEnum
        )
        viewModel.initSession(appt)
    }

    private fun bindHeaderData() {
        val currentUid = (requireActivity().application as MindGuardApp).container.authRepository.currentUserId.orEmpty()
        val isDoctor = currentUid.isNotEmpty() && currentUid == professionalId

        if (isDoctor) {
            binding.tvRoomParticipantName.text = patientUserName.ifBlank {
                if (patientUserId.isNotBlank()) "Patient (${patientUserId.take(6)})" else "Patient Session"
            }
            binding.tvRoomParticipantTitle.text = "Active Clinical Teleconsultation"
        } else {
            binding.tvRoomParticipantName.text = professionalName
            binding.tvRoomParticipantTitle.text = professionalTitle
        }

        val dateFormat = SimpleDateFormat("EEE, MMM d • hh:mm a", Locale.getDefault())
        binding.tvRoomScheduledTime.text = dateFormat.format(Date(scheduledTime))
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        binding.btnDoctorStartVideoCall.setOnClickListener {
            viewModel.startCall(ConsultationMode.VIDEO)
        }

        binding.btnDoctorStartVoiceCall.setOnClickListener {
            viewModel.startCall(ConsultationMode.AUDIO)
        }

        binding.btnPatientJoinVideoCall.setOnClickListener {
            viewModel.startCall(ConsultationMode.VIDEO)
        }

        binding.btnPatientJoinVoiceCall.setOnClickListener {
            viewModel.startCall(ConsultationMode.AUDIO)
        }

        binding.cardOpenChat.setOnClickListener {
            val partnerTitle = if (viewModel.isDoctor.value == true) {
                patientUserName.ifBlank { "Patient" }
            } else {
                professionalName
            }
            val bundle = bundleOf(
                "sessionId" to viewModel.sessionId,
                "appointmentId" to appointmentId,
                "doctorName" to partnerTitle
            )
            findNavController().navigate(R.id.action_consultationRoom_to_chat, bundle)
        }
    }

    private fun observeViewModel() {
        viewModel.unauthorizedError.observe(viewLifecycleOwner) { msg ->
            if (!msg.isNullOrBlank()) {
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                findNavController().navigateUp()
            }
        }

        viewModel.callError.observe(viewLifecycleOwner) { msg ->
            if (!msg.isNullOrBlank()) {
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                viewModel.clearCallError()
            }
        }

        viewModel.session.observe(viewLifecycleOwner) { session ->
            if (session != null) {
                when (session.status) {
                    "ACTIVE" -> {
                        binding.tvSessionLiveBadge.text = "● LIVE"
                        binding.tvSessionLiveBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.success))
                    }
                    "ENDED", "CANCELLED", "DECLINED" -> {
                        binding.tvSessionLiveBadge.text = "● ${session.status}"
                        binding.tvSessionLiveBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
                    }
                    else -> {
                        binding.tvSessionLiveBadge.text = "● READY"
                        binding.tvSessionLiveBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.success))
                    }
                }
            }
        }

        viewModel.isDoctor.observe(viewLifecycleOwner) { isDoctor ->
            if (isDoctor) {
                binding.cardDoctorCallAction.visibility = View.VISIBLE
                binding.cardPatientStandby.visibility = View.GONE
            } else {
                binding.cardDoctorCallAction.visibility = View.GONE
                binding.cardPatientStandby.visibility = View.VISIBLE
            }
        }

        viewModel.incomingCall.observe(viewLifecycleOwner) { session ->
            if (session != null && activeIncomingDialog == null) {
                activeIncomingDialog = IncomingCallDialog(
                    session = session,
                    onAccept = { acceptedSession ->
                        activeIncomingDialog = null
                        viewModel.acceptCall(acceptedSession)
                    },
                    onDecline = { declinedSession ->
                        activeIncomingDialog = null
                        viewModel.declineCall(declinedSession)
                        Toast.makeText(requireContext(), "Call declined", Toast.LENGTH_SHORT).show()
                    }
                )
                activeIncomingDialog?.show(parentFragmentManager, IncomingCallDialog.TAG)
            }
        }

        viewModel.navigateToCall.observe(viewLifecycleOwner) { callSession ->
            if (callSession != null) {
                viewModel.onCallNavigated()
                val isDoc = viewModel.isDoctor.value == true
                val partnerName = if (isDoc) {
                    callSession.userName.ifBlank { patientUserName.ifBlank { "Patient" } }
                } else {
                    callSession.professionalName.ifBlank { professionalName }
                }
                val canonicalZego = "zego_room_${appointmentId.removePrefix("session_")}"
                val bundle = bundleOf(
                    "sessionId" to callSession.sessionId,
                    "appointmentId" to callSession.appointmentId,
                    "doctorName" to partnerName,
                    "consultationMode" to callSession.mode.name,
                    "zegoRoomId" to (callSession.zegoRoomId?.ifBlank { null } ?: canonicalZego)
                )
                findNavController().navigate(R.id.action_consultationRoom_to_call, bundle)
            }
        }
    }

    override fun onDestroyView() {
        activeIncomingDialog?.dismissAllowingStateLoss()
        activeIncomingDialog = null
        super.onDestroyView()
        _binding = null
    }
}
