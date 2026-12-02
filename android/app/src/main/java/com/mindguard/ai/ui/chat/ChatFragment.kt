package com.mindguard.ai.ui.chat

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.databinding.FragmentChatBinding
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.launch

class ChatFragment : Fragment() {

    private var _binding: FragmentChatBinding? = null
    private val binding get() = _binding!!

    private val sessionId by lazy { arguments?.getString("sessionId").orEmpty() }
    private val doctorName by lazy { arguments?.getString("doctorName") ?: "Consultant" }
    private val appointmentId by lazy { arguments?.getString("appointmentId").orEmpty() }

    private val viewModel: ChatViewModel by viewModels {
        val container = (requireActivity().application as MindGuardApp).container
        ChatViewModelFactory(container.consultationRepository, container.authRepository, sessionId)
    }

    private lateinit var adapter: ChatAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvChatPartnerName.text = doctorName

        setupRecyclerView()
        setupListeners()
        observeViewModel()
    }

    private fun setupRecyclerView() {
        adapter = ChatAdapter(viewModel.currentUserId)
        val layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        binding.rvChatMessages.layoutManager = layoutManager
        binding.rvChatMessages.adapter = adapter
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        binding.btnSendMessage.setOnClickListener {
            val text = binding.etMessageInput.text?.toString().orEmpty()
            if (text.isNotBlank()) {
                viewModel.sendMessage(text)
                binding.etMessageInput.setText("")
            }
        }

        binding.btnChatCallAction.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val appContainer = (requireActivity().application as MindGuardApp).container
                val currentUid = appContainer.authRepository.currentUserId.orEmpty()
                if (currentUid.isBlank()) {
                    Toast.makeText(requireContext(), "Sign in required to place calls.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val userProfile = (appContainer.authRepository.getCurrentUserProfile() as? Resource.Success)?.data
                val sessionRes = appContainer.consultationRepository.getConsultationSession(sessionId)
                if (sessionRes !is Resource.Success) {
                    Toast.makeText(requireContext(), "Unable to verify session participants.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val sessionData = sessionRes.data
                if (sessionData.userId != currentUid && sessionData.professionalId != currentUid) {
                    Toast.makeText(requireContext(), "Unauthorized session access.", Toast.LENGTH_LONG).show()
                    return@launch
                }

                val isProfessional = userProfile?.role.equals(UserRole.PROFESSIONAL.name, ignoreCase = true) ||
                    (sessionData.professionalId.isNotBlank() && currentUid == sessionData.professionalId)

                val receiverUid = if (isProfessional) sessionData.userId else sessionData.professionalId
                if (receiverUid.isBlank()) {
                    Toast.makeText(requireContext(), "Recipient is missing from this session.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val callerName = userProfile?.displayName?.ifBlank { null } ?: if (isProfessional) "Doctor" else "Patient"
                val zegoRoom = sessionData.zegoRoomId?.ifBlank { null }
                    ?: "zego_room_${appointmentId.removePrefix("session_")}"

                val initRes = appContainer.consultationRepository.initiateCall(
                    sessionId = sessionId,
                    callerId = currentUid,
                    callerName = callerName,
                    receiverId = receiverUid,
                    zegoRoomId = zegoRoom,
                    mode = ConsultationMode.VIDEO
                )
                if (initRes is Resource.Error) {
                    Toast.makeText(requireContext(), initRes.message, Toast.LENGTH_LONG).show()
                    return@launch
                }

                val bundle = bundleOf(
                    "sessionId" to sessionId,
                    "appointmentId" to appointmentId,
                    "doctorName" to doctorName,
                    "consultationMode" to "VIDEO",
                    "zegoRoomId" to zegoRoom
                )
                findNavController().navigate(R.id.action_chat_to_call, bundle)
            }
        }
    }

    private fun observeViewModel() {
        viewModel.messages.observe(viewLifecycleOwner) { messages ->
            adapter.submitList(messages)
            if (messages.isNotEmpty()) {
                binding.rvChatMessages.smoothScrollToPosition(messages.size - 1)
            }
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { err ->
            if (!err.isNullOrBlank()) {
                Toast.makeText(requireContext(), err, Toast.LENGTH_SHORT).show()
                viewModel.clearError()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
