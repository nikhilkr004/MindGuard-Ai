package com.mindguard.ai.ui.chat

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.ChatMessage
import com.mindguard.ai.data.repository.AuthRepository
import com.mindguard.ai.data.repository.ConsultationRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ChatViewModel(
    private val consultationRepository: ConsultationRepository,
    private val authRepository: AuthRepository,
    private val sessionId: String
) : ViewModel() {

    private val _messages = MutableLiveData<List<ChatMessage>>(emptyList())
    val messages: LiveData<List<ChatMessage>> = _messages

    private val _errorMessage = MutableLiveData<String?>()
    val errorMessage: LiveData<String?> = _errorMessage

    val currentUserId: String
        get() = authRepository.currentUserId.orEmpty()

    init {
        observeMessages()
    }

    private fun observeMessages() {
        viewModelScope.launch {
            consultationRepository.getMessagesFlow(sessionId)
                .catch { err ->
                    _errorMessage.value = err.localizedMessage ?: "Failed to sync messages"
                }
                .collectLatest { list ->
                    _messages.value = list
                }
        }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return

        val uid = currentUserId
        if (uid.isBlank()) {
            _errorMessage.value = "You must be signed in to send messages."
            return
        }

        viewModelScope.launch {
            val userProfile = authRepository.getCurrentUserProfile()
            val userName = if (userProfile is Resource.Success) {
                userProfile.data.displayName.ifBlank { "Participant" }
            } else {
                "Participant"
            }

            when (val res = consultationRepository.sendMessage(sessionId, uid, userName, trimmed)) {
                is Resource.Error -> _errorMessage.value = res.message
                else -> Unit
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }
}

class ChatViewModelFactory(
    private val consultationRepository: ConsultationRepository,
    private val authRepository: AuthRepository,
    private val sessionId: String
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return ChatViewModel(consultationRepository, authRepository, sessionId) as T
    }
}
