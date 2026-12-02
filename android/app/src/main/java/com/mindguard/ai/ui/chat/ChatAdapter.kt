package com.mindguard.ai.ui.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.mindguard.ai.data.model.ChatMessage
import com.mindguard.ai.databinding.ItemChatMessageBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChatAdapter(
    private val currentUserId: String
) : RecyclerView.Adapter<ChatAdapter.ChatViewHolder>() {

    private val messages = mutableListOf<ChatMessage>()
    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())

    fun submitList(list: List<ChatMessage>) {
        messages.clear()
        messages.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val binding = ItemChatMessageBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ChatViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        holder.bind(messages[position])
    }

    override fun getItemCount(): Int = messages.size

    inner class ChatViewHolder(
        private val binding: ItemChatMessageBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(message: ChatMessage) {
            val isSentByMe = message.senderId == currentUserId || currentUserId.isBlank() && message.senderId == "current_user"

            if (isSentByMe) {
                binding.layoutSentMessage.visibility = View.VISIBLE
                binding.layoutReceivedMessage.visibility = View.GONE
                binding.tvSentText.text = message.text
                binding.tvSentTime.text = timeFormat.format(Date(message.timestamp))
            } else {
                binding.layoutSentMessage.visibility = View.GONE
                binding.layoutReceivedMessage.visibility = View.VISIBLE
                binding.tvReceivedSenderName.text = message.senderName.ifBlank { "Doctor" }
                binding.tvReceivedText.text = message.text
                binding.tvReceivedTime.text = timeFormat.format(Date(message.timestamp))
            }
        }
    }
}
