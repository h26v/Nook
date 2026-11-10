package vn.ltdd.nook.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.User

data class ChatState(
    val conversation: Conversation? = null,
    val messages: List<Message> = emptyList(),
    val users: Map<String, User> = emptyMap(),
    val meId: String = "me",
)

class ChatViewModel(private val repository: ChatRepository, val conversationId: String) : ViewModel() {

    val state: StateFlow<ChatState> = combine(
        repository.conversations,
        repository.messages(conversationId),
        repository.users,
        repository.currentUser,
    ) { conversations, messages, users, me ->
        ChatState(conversations.firstOrNull { it.id == conversationId }, messages, users, me?.id ?: "me")
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatState())

    /** Draft text, kept in the ViewModel so it survives rotation. */
    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()

    private var attachmentSeed = 0

    fun onDraft(value: String) {
        _draft.value = value
    }

    fun sendText() {
        val text = _draft.value.trim()
        if (text.isEmpty()) return
        _draft.value = ""
        send(MessageBody.Text(text))
    }

    // UI build: attachments are simulated. With a back end this opens Photo Picker / SAF and uploads for real.
    fun sendPhoto() = send(MessageBody.Photo(hue = (attachmentSeed++ * 67f + 30f) % 360f, aspect = listOf(1.3f, 0.8f, 1f)[attachmentSeed % 3]))

    fun sendFile() = send(MessageBody.FileDoc(listOf("bao-cao-do-an.docx", "slide-demo.pptx", "app-release.apk")[attachmentSeed++ % 3], 1_840_000L + attachmentSeed * 312_000L))

    fun sendVoice() = send(MessageBody.Voice(seconds = 6 + (attachmentSeed++ * 7) % 40))

    private fun send(body: MessageBody) {
        viewModelScope.launch { repository.send(conversationId, body) }
    }

    /** Incoming messages count as read while the chat is open. */
    fun markRead() = repository.markRead(conversationId)

    fun togglePin() = repository.togglePin(conversationId)
}
