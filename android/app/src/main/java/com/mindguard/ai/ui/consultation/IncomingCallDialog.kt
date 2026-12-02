package com.mindguard.ai.ui.consultation

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.fragment.app.DialogFragment
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.data.model.ConsultationSession
import com.mindguard.ai.databinding.DialogIncomingCallBinding

class IncomingCallDialog(
    private val session: ConsultationSession,
    private val onAccept: (ConsultationSession) -> Unit,
    private val onDecline: (ConsultationSession) -> Unit
) : DialogFragment() {

    private var _binding: DialogIncomingCallBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogIncomingCallBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(false)
        return dialog
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvIncomingCallerName.text = if (!session.callerName.isNullOrBlank()) session.callerName else (if (session.professionalName.isNotBlank()) session.professionalName else "Clinical Practitioner")
        binding.tvIncomingCallerTitle.text = session.professionalTitle.ifBlank { "Mental Health Specialist" }

        binding.tvIncomingCallTypeBadge.text = when (session.mode) {
            ConsultationMode.VIDEO -> "📹 Incoming ZegoCloud Video Consultation..."
            ConsultationMode.AUDIO -> "🎙️ Incoming Voice Consultation..."
            ConsultationMode.CHAT -> "💬 Consultation Session Started..."
        }

        binding.btnAcceptCall.setOnClickListener {
            dismiss()
            onAccept(session)
        }

        binding.btnDeclineCall.setOnClickListener {
            dismiss()
            onDecline(session)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "IncomingCallDialog"
    }
}
