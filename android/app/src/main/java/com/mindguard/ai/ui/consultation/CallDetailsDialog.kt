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
import com.mindguard.ai.databinding.DialogCallDetailsBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallDetailsDialog(
    private val doctorName: String,
    private val durationSeconds: Long,
    private val consultationMode: String,
    private val summaryNotes: String?,
    private val concludedAtMillis: Long = System.currentTimeMillis(),
    private val onDismissAction: () -> Unit
) : DialogFragment() {

    private var _binding: DialogCallDetailsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogCallDetailsBinding.inflate(inflater, container, false)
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

        binding.tvDetailsDoctorName.text = doctorName
        val minutes = durationSeconds / 60
        val seconds = durationSeconds % 60
        binding.tvDetailsDuration.text = "${minutes}m ${seconds}s"
        binding.tvDetailsMode.text = consultationMode

        val dateFormat = SimpleDateFormat("MMM d, yyyy • hh:mm a", Locale.getDefault())
        binding.tvDetailsTime.text = dateFormat.format(Date(if (concludedAtMillis > 0L) concludedAtMillis else System.currentTimeMillis()))

        if (!summaryNotes.isNullOrBlank()) {
            binding.tvDetailsNotes.text = summaryNotes
        }

        binding.btnDetailsDone.setOnClickListener {
            dismiss()
            onDismissAction()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "CallDetailsDialog"
    }
}
