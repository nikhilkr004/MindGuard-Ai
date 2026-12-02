package com.mindguard.ai.ui.consultation

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.mindguard.ai.R
import com.mindguard.ai.data.model.Appointment
import com.mindguard.ai.data.model.AppointmentStatus
import com.mindguard.ai.data.model.ConsultationMode
import com.mindguard.ai.databinding.ItemAppointmentCardBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppointmentsAdapter(
    private var currentUserId: String? = null,
    private val onJoinClicked: (Appointment) -> Unit,
    private val onAcceptClicked: (Appointment) -> Unit = {},
    private val onDeclineClicked: (Appointment) -> Unit = {},
    private val onRescheduleClicked: (Appointment) -> Unit = {},
    private val onCancelClicked: (Appointment) -> Unit = {},
    private val onViewHistoryDetailsClicked: (Appointment) -> Unit = {}
) : RecyclerView.Adapter<AppointmentsAdapter.AppointmentViewHolder>() {

    private val appointments = mutableListOf<Appointment>()
    private val dateFormat = SimpleDateFormat("EEE, MMM d • hh:mm a", Locale.getDefault())

    fun updateCurrentUserId(uid: String?) {
        currentUserId = uid
        notifyDataSetChanged()
    }

    fun submitList(list: List<Appointment>) {
        appointments.clear()
        appointments.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppointmentViewHolder {
        val binding = ItemAppointmentCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return AppointmentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AppointmentViewHolder, position: Int) {
        holder.bind(appointments[position])
    }

    override fun getItemCount(): Int = appointments.size

    inner class AppointmentViewHolder(
        private val binding: ItemAppointmentCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(appointment: Appointment) {
            val ctx = binding.root.context
            val isDoctorViewer = !currentUserId.isNullOrBlank() && currentUserId == appointment.professionalId

            if (isDoctorViewer) {
                binding.tvApptProfName.text = "Patient: ${appointment.userName.ifBlank { "Client" }}"
                binding.tvApptProfTitle.text = if (!appointment.notes.isNullOrBlank()) {
                    appointment.notes
                } else {
                    "Mental Health Teleconsultation"
                }
            } else {
                binding.tvApptProfName.text = appointment.professionalName.ifBlank { "Practitioner" }
                binding.tvApptProfTitle.text = appointment.professionalTitle.ifBlank { "Clinical Specialist" }
            }

            binding.tvApptTime.text = dateFormat.format(
                Date(if (appointment.scheduledTime > 0) appointment.scheduledTime else appointment.createdAt)
            )

            binding.tvApptMode.text = when (appointment.mode) {
                ConsultationMode.VIDEO -> "📹 ZegoCloud Video"
                ConsultationMode.AUDIO -> "🎙️ Voice Call"
                ConsultationMode.CHAT -> "💬 1-on-1 Chat"
            }

            // Status Badge Styling
            binding.tvApptStatus.text = when (appointment.status) {
                AppointmentStatus.PENDING -> "PENDING APPROVAL"
                AppointmentStatus.CONFIRMED -> "CONFIRMED"
                AppointmentStatus.COMPLETED -> "COMPLETED"
                AppointmentStatus.DECLINED -> "DECLINED"
                AppointmentStatus.CANCELLED -> "CANCELLED"
            }

            when (appointment.status) {
                AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED -> {
                    binding.tvApptStatus.setTextColor(ContextCompat.getColor(ctx, R.color.risk_low))
                    binding.tvApptStatus.setBackgroundResource(R.drawable.bg_badge_low)
                }
                AppointmentStatus.PENDING -> {
                    binding.tvApptStatus.setTextColor(ContextCompat.getColor(ctx, R.color.risk_moderate))
                    binding.tvApptStatus.setBackgroundResource(R.drawable.bg_badge_moderate)
                }
                AppointmentStatus.CANCELLED, AppointmentStatus.DECLINED -> {
                    binding.tvApptStatus.setTextColor(ContextCompat.getColor(ctx, R.color.risk_high))
                    binding.tvApptStatus.setBackgroundResource(R.drawable.bg_badge_high)
                }
            }

            // Reset visibility
            binding.layoutDoctorDecisionActions.visibility = View.GONE
            binding.layoutSecondaryActions.visibility = View.GONE
            binding.layoutApptMeta.visibility = View.GONE
            binding.btnJoinConsultation.visibility = View.VISIBLE
            binding.btnJoinConsultation.isEnabled = true

            when (appointment.status) {
                AppointmentStatus.PENDING -> {
                    if (isDoctorViewer) {
                        binding.layoutDoctorDecisionActions.visibility = View.VISIBLE
                        binding.btnAcceptAppt.setOnClickListener { onAcceptClicked(appointment) }
                        binding.btnDeclineAppt.setOnClickListener { onDeclineClicked(appointment) }

                        binding.btnJoinConsultation.visibility = View.GONE
                        binding.layoutSecondaryActions.visibility = View.VISIBLE
                        binding.btnCancelAppt.visibility = View.GONE
                        binding.btnRescheduleAppt.setOnClickListener { onRescheduleClicked(appointment) }
                    } else {
                        binding.layoutApptMeta.visibility = View.VISIBLE
                        binding.tvApptOutcomeSummary.text = "Awaiting clinician confirmation"
                        binding.tvApptMetaNotes.text = "You will be able to start the call once accepted."

                        binding.btnJoinConsultation.visibility = View.GONE
                        binding.layoutSecondaryActions.visibility = View.VISIBLE
                        binding.btnCancelAppt.visibility = View.VISIBLE
                        binding.btnRescheduleAppt.setOnClickListener { onRescheduleClicked(appointment) }
                        binding.btnCancelAppt.setOnClickListener { onCancelClicked(appointment) }
                    }
                }
                AppointmentStatus.CONFIRMED -> {
                    binding.btnJoinConsultation.text = "Enter Consultation Room"
                    binding.btnJoinConsultation.setIconResource(
                        when (appointment.mode) {
                            ConsultationMode.VIDEO -> R.drawable.ic_video
                            ConsultationMode.AUDIO -> R.drawable.ic_phone
                            ConsultationMode.CHAT -> R.drawable.ic_chat
                        }
                    )
                    binding.btnJoinConsultation.setOnClickListener { onJoinClicked(appointment) }

                    binding.layoutSecondaryActions.visibility = View.VISIBLE
                    binding.btnCancelAppt.visibility = View.VISIBLE
                    binding.btnRescheduleAppt.setOnClickListener { onRescheduleClicked(appointment) }
                    binding.btnCancelAppt.setOnClickListener { onCancelClicked(appointment) }
                }
                AppointmentStatus.COMPLETED, AppointmentStatus.CANCELLED, AppointmentStatus.DECLINED -> {
                    binding.layoutApptMeta.visibility = View.VISIBLE
                    val durationStr = formatDuration(appointment.callDurationSeconds)
                    val outcomeLabel = appointment.callOutcome ?: appointment.status.name
                    val callTimeLabel = appointment.callStartedAt?.let {
                        " • Started ${SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(it))}"
                    } ?: ""
                    binding.tvApptOutcomeSummary.text = if (appointment.callDurationSeconds > 0L) {
                        "Outcome: $outcomeLabel • Duration: $durationStr$callTimeLabel"
                    } else {
                        "Outcome: $outcomeLabel"
                    }
                    binding.tvApptMetaNotes.text = appointment.consultationSummary
                        ?: appointment.statusReason
                        ?: if (appointment.status == AppointmentStatus.COMPLETED) {
                            "Consultation concluded."
                        } else {
                            "Appointment ${appointment.status.name.lowercase()}."
                        }

                    if (appointment.status == AppointmentStatus.COMPLETED) {
                        binding.btnJoinConsultation.text = "View Call Summary & Notes"
                        binding.btnJoinConsultation.setIconResource(R.drawable.ic_shield_check)
                        binding.btnJoinConsultation.setOnClickListener { onViewHistoryDetailsClicked(appointment) }
                    } else {
                        binding.btnJoinConsultation.visibility = View.GONE
                    }
                }
            }
        }

        private fun formatDuration(seconds: Long): String {
            val mins = seconds / 60
            val secs = seconds % 60
            return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
        }
    }
}
