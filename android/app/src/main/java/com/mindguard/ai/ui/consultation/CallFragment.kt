package com.mindguard.ai.ui.consultation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.consultation.zego.CallConnectionState
import com.mindguard.ai.data.repository.AppointmentRepository
import com.mindguard.ai.databinding.FragmentCallBinding
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class CallFragment : Fragment() {

    private var _binding: FragmentCallBinding? = null
    private val binding get() = _binding!!

    private val container by lazy { (requireActivity().application as MindGuardApp).container }
    private val callManager by lazy { container.zegoCallManager }
    private val consultationRepo by lazy { container.consultationRepository }
    private val appointmentRepo: AppointmentRepository by lazy { container.appointmentRepository }

    private var sessionId: String = ""
    private var appointmentId: String = ""
    private var doctorName: String = "Practitioner"
    private var consultationMode: String = "VIDEO"
    private var zegoRoomId: String = ""
    private var currentParticipantName: String = "Participant"
    private var allowAudioOnlyFallback = false

    private val isTerminating = AtomicBoolean(false)
    private var hasShownFailurePrompt = false

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val cameraGranted = permissions[Manifest.permission.CAMERA]
            ?: (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)

        val wantsVideo = consultationMode.equals("VIDEO", ignoreCase = true)

        if (!audioGranted) {
            showPermissionDeniedDialog("Microphone permission is required for audio and video consultations.")
            return@registerForActivityResult
        }

        if (wantsVideo && !cameraGranted) {
            allowAudioOnlyFallback = true
            Toast.makeText(
                requireContext(),
                "Camera permission denied — continuing in audio-only mode.",
                Toast.LENGTH_LONG
            ).show()
        } else {
            allowAudioOnlyFallback = false
        }

        authorizeAndStartZegoCall()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        sessionId = arguments?.getString("sessionId").orEmpty()
        appointmentId = arguments?.getString("appointmentId").orEmpty()
            .ifBlank { sessionId.removePrefix("session_") }
        if (sessionId.isBlank() && appointmentId.isNotBlank()) {
            sessionId = "session_$appointmentId"
        }
        doctorName = arguments?.getString("doctorName") ?: "Practitioner"
        consultationMode = arguments?.getString("consultationMode") ?: "VIDEO"
        zegoRoomId = arguments?.getString("zegoRoomId")?.ifBlank { null }
            ?: "zego_room_${sessionId.removePrefix("session_")}"

        binding.tvCallHeaderTitle.text = doctorName
        binding.tvRemoteCallName.text = doctorName

        setupControls()
        observeCallState()
        observeSessionEvents()

        checkPermissionsAndStart()
    }

    private fun observeSessionEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (sessionId.isNotBlank()) {
                consultationRepo.getSessionFlow(sessionId)
                    .catch { }
                    .collectLatest { updated ->
                        if (updated == null || !isAdded) return@collectLatest
                        val uid = container.authRepository.currentUserId.orEmpty()
                        if (uid.isBlank() || (updated.userId != uid && updated.professionalId != uid)) {
                            Toast.makeText(requireContext(), "Unauthorized consultation room.", Toast.LENGTH_LONG).show()
                            exitCallScreenWithoutCompletion()
                            return@collectLatest
                        }

                        if (updated.callStatus == "DECLINED" && !isTerminating.get()) {
                            Toast.makeText(requireContext(), "Call was declined by recipient", Toast.LENGTH_LONG).show()
                            terminateCall(remoteEndedOutcome = "DECLINED")
                        } else if (updated.callStatus == "ENDED" && !isTerminating.get()) {
                            Toast.makeText(requireContext(), "Other participant ended the call", Toast.LENGTH_SHORT).show()
                            terminateCall(remoteEndedOutcome = updated.callOutcome ?: "ENDED_BY_PEER")
                        }
                    }
            }
        }
    }

    private fun checkPermissionsAndStart() {
        if (!callManager.hasValidCredentials()) {
            binding.tvRemoteCallStatus.text = "Video calling is not configured (missing ZegoCloud AppID/AppSign)."
            showCallErrorDialog("Video calling credentials are missing. Check android/local.properties or .env.example setup.")
            return
        }

        val wantsVideo = consultationMode.equals("VIDEO", ignoreCase = true)
        val hasAudio = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val hasCamera = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        val missing = mutableListOf<String>()
        if (!hasAudio) missing.add(Manifest.permission.RECORD_AUDIO)
        if (wantsVideo && !hasCamera) missing.add(Manifest.permission.CAMERA)

        if (missing.isEmpty()) {
            allowAudioOnlyFallback = false
            authorizeAndStartZegoCall()
        } else {
            requestPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun showPermissionDeniedDialog(message: String) {
        if (!isAdded) return
        binding.tvRemoteCallStatus.text = message
        AlertDialog.Builder(requireContext())
            .setTitle("Permissions Required")
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Grant Permission") { _, _ -> checkPermissionsAndStart() }
            .setNegativeButton("Exit Call") { _, _ -> terminateCall(forceOutcome = "CANCELLED") }
            .show()
    }

    private fun showCallErrorDialog(message: String) {
        if (!isAdded || hasShownFailurePrompt) return
        hasShownFailurePrompt = true
        AlertDialog.Builder(requireContext())
            .setTitle("Unable to Connect Call")
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Retry") { _, _ ->
                hasShownFailurePrompt = false
                checkPermissionsAndStart()
            }
            .setNegativeButton("Leave") { _, _ ->
                terminateCall(forceOutcome = "FAILED")
            }
            .show()
    }

    private fun authorizeAndStartZegoCall() {
        val currentUserId = container.authRepository.currentUserId
        if (currentUserId.isNullOrBlank()) {
            Toast.makeText(requireContext(), "Sign in required to join calls.", Toast.LENGTH_LONG).show()
            exitCallScreenWithoutCompletion()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            if (sessionId.isNotBlank()) {
                val sessionRes = consultationRepo.getConsultationSession(sessionId)
                if (sessionRes is Resource.Success) {
                    val session = sessionRes.data
                    if (session.userId != currentUserId && session.professionalId != currentUserId) {
                        Toast.makeText(requireContext(), "You are not an authorized participant for this room.", Toast.LENGTH_LONG).show()
                        exitCallScreenWithoutCompletion()
                        return@launch
                    }
                    currentParticipantName = if (currentUserId == session.professionalId) {
                        session.professionalName.ifBlank { "Doctor" }
                    } else {
                        session.userName.ifBlank { "Patient" }
                    }
                }
            }

            if (!isAdded || _binding == null) return@launch
            val isVideo = consultationMode.equals("VIDEO", ignoreCase = true) && !allowAudioOnlyFallback
            callManager.joinRoom(
                roomId = zegoRoomId,
                userId = currentUserId,
                userName = currentParticipantName,
                isVideo = isVideo,
                localView = binding.textureLocalVideo,
                remoteView = binding.textureRemoteVideo
            )
        }
    }

    private fun setupControls() {
        binding.btnToggleMic.setOnClickListener {
            callManager.toggleMic()
        }

        binding.btnToggleVideo.setOnClickListener {
            if (allowAudioOnlyFallback) {
                Toast.makeText(requireContext(), "Camera permission is not granted.", Toast.LENGTH_SHORT).show()
            } else {
                callManager.toggleVideo()
            }
        }

        binding.btnSwitchCamera.setOnClickListener {
            callManager.switchCamera()
            Toast.makeText(requireContext(), "Camera switched", Toast.LENGTH_SHORT).show()
        }

        binding.btnToggleSpeaker.setOnClickListener {
            callManager.toggleSpeaker()
        }

        binding.btnEndCall.setOnClickListener {
            terminateCall()
        }
    }

    private fun observeCallState() {
        viewLifecycleOwner.lifecycleScope.launch {
            callManager.callState.collectLatest { state ->
                if (_binding == null) return@collectLatest

                val minutes = state.durationSeconds / 60
                val seconds = state.durationSeconds % 60
                binding.tvCallDurationTimer.text = String.format("%02d:%02d", minutes, seconds)

                binding.btnToggleMic.setImageResource(
                    if (state.isMicMuted) R.drawable.ic_mic_off else R.drawable.ic_mic
                )
                binding.btnToggleMic.backgroundTintList = ContextCompat.getColorStateList(
                    requireContext(),
                    if (state.isMicMuted) R.color.card_border else R.color.surface_2
                )

                binding.btnToggleVideo.setImageResource(
                    if (state.isVideoDisabled) R.drawable.ic_video_off else R.drawable.ic_video
                )
                binding.cardLocalPip.visibility = if (state.isVideoDisabled) View.GONE else View.VISIBLE

                if (state.hasRemoteUser && state.connectionState == CallConnectionState.CONNECTED) {
                    binding.textureRemoteVideo.visibility = View.VISIBLE
                    binding.layoutRemotePlaceholder.visibility = View.GONE
                } else {
                    binding.textureRemoteVideo.visibility = View.INVISIBLE
                    binding.layoutRemotePlaceholder.visibility = View.VISIBLE
                    binding.tvRemoteCallStatus.text = when (state.connectionState) {
                        CallConnectionState.IDLE,
                        CallConnectionState.CONNECTING -> "Connecting to consultation room..."
                        CallConnectionState.WAITING_FOR_PEER -> "Waiting for other participant to connect..."
                        CallConnectionState.CONNECTED -> "Connected"
                        CallConnectionState.RECONNECTING -> "Reconnecting audio/video stream..."
                        CallConnectionState.FAILED -> state.errorMessage ?: "Connection failed"
                        CallConnectionState.ENDED -> "Call ended"
                    }
                }

                if (state.connectionState == CallConnectionState.FAILED && !state.errorMessage.isNullOrBlank()) {
                    showCallErrorDialog(state.errorMessage)
                }

                binding.btnToggleSpeaker.backgroundTintList = ContextCompat.getColorStateList(
                    requireContext(),
                    if (state.isSpeakerOn) R.color.primary else R.color.surface_2
                )
            }
        }
    }

    private fun terminateCall(
        remoteEndedOutcome: String? = null,
        forceOutcome: String? = null
    ) {
        if (!isTerminating.compareAndSet(false, true)) return

        val leaveResult = callManager.leaveRoom()
        val duration = leaveResult.durationSeconds

        // Never mark a call COMPLETED if a connection was never established
        val outcome = forceOutcome ?: when (remoteEndedOutcome) {
            "DECLINED" -> "DECLINED"
            null -> {
                if (leaveResult.wasConnected && duration > 0L) "COMPLETED"
                else if (leaveResult.wasConnected) "COMPLETED"
                else "CANCELLED"
            }
            else -> {
                if (leaveResult.wasConnected && duration > 0L) "COMPLETED" else remoteEndedOutcome
            }
        }

        val mins = duration / 60
        val secs = duration % 60
        val durationText = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
        val summaryNotes = when (outcome) {
            "COMPLETED" -> "Completed ${consultationMode.lowercase()} teleconsultation ($durationText)."
            "DECLINED" -> "Call was declined before connecting."
            "FAILED" -> "Call failed to connect."
            else -> "Call ended before remote connection was established."
        }

        val modeLabel = if (consultationMode.equals("VIDEO", ignoreCase = true)) {
            "ZegoCloud HD Video"
        } else {
            "ZegoCloud Voice"
        }

        viewLifecycleOwner.lifecycleScope.launch {
            if (remoteEndedOutcome != "DECLINED") {
                consultationRepo.endCall(
                    sessionId = sessionId,
                    durationSeconds = duration,
                    summaryNotes = summaryNotes,
                    startedAtMillis = leaveResult.startedAtMillis,
                    endedAtMillis = leaveResult.endedAtMillis,
                    outcome = outcome
                )
            } else if (appointmentId.isNotBlank()) {
                appointmentRepo.completeAppointment(
                    appointmentId = appointmentId,
                    callStartedAt = leaveResult.startedAtMillis,
                    callEndedAt = leaveResult.endedAtMillis,
                    durationSeconds = duration,
                    outcome = "DECLINED",
                    summaryNotes = summaryNotes
                )
            }

            if (!isAdded || parentFragmentManager.isStateSaved) {
                exitCallScreenWithoutCompletion()
                return@launch
            }

            val dialog = CallDetailsDialog(
                doctorName = doctorName,
                durationSeconds = duration,
                consultationMode = "$modeLabel • $outcome",
                summaryNotes = summaryNotes,
                concludedAtMillis = leaveResult.endedAtMillis
            ) {
                exitCallScreenWithoutCompletion()
            }
            dialog.show(parentFragmentManager, CallDetailsDialog.TAG)
        }
    }

    private fun exitCallScreenWithoutCompletion() {
        if (!isAdded) return
        val popped = findNavController().popBackStack(R.id.appointmentsFragment, false)
        if (!popped) {
            if (!findNavController().navigateUp()) {
                findNavController().navigate(R.id.homeFragment)
            }
        }
    }

    override fun onDestroyView() {
        callManager.releaseMediaIfActive()
        super.onDestroyView()
        _binding = null
    }
}
