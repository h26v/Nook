package vn.ltdd.nook.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.data.Attachment
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.media.AttachmentSource
import vn.ltdd.nook.data.CallLog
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
    /** Messages and calls of this conversation together, oldest first. */
    val timeline: List<TimelineItem> = emptyList(),
)

enum class MessageAction { Edit, Recall, Delete }

/** What the current user can do with a message: change or take back their own, and delete any for themselves. */
fun Message.actionsFor(meId: String): List<MessageAction> = when {
    status == MessageStatus.Sending -> emptyList()
    // It never reached the server, so there is nothing to change there.
    status == MessageStatus.Failed || senderId != meId || body == MessageBody.Recalled -> listOf(MessageAction.Delete)
    body is MessageBody.Text -> listOf(MessageAction.Edit, MessageAction.Recall, MessageAction.Delete)
    else -> listOf(MessageAction.Recall, MessageAction.Delete)
}

/** One entry in a chat. */
sealed interface TimelineItem {
    val key: String
    val at: Long

    data class Sent(val message: Message) : TimelineItem {
        override val key: String get() = message.id
        override val at: Long get() = message.sentAt
    }

    data class Called(val call: CallLog) : TimelineItem {
        override val key: String get() = "call-${call.id}"
        override val at: Long get() = call.at
    }

    companion object {
        /** As many messages as the app loads for a chat; with this many there may be older ones it does not have. */
        private const val MESSAGE_PAGE = 50

        /**
         * Puts [calls] between [messages] (oldest first) without changing the order of the messages. Calls from
         * before the oldest loaded message are left out when the history may be cut off there.
         */
        fun merge(messages: List<Message>, calls: List<CallLog>): List<TimelineItem> {
            val start = if (messages.size >= MESSAGE_PAGE) messages.first().sentAt else Long.MIN_VALUE
            val waiting = ArrayDeque(calls.filter { it.at >= start }.sortedBy { it.at })
            return buildList {
                for (message in messages) {
                    while (waiting.isNotEmpty() && waiting.first().at < message.sentAt) add(Called(waiting.removeFirst()))
                    add(Sent(message))
                }
                waiting.forEach { add(Called(it)) }
            }
        }
    }
}

/**
 * @param media reads picked files and records voice notes. Null in unit tests, where attachments are simulated.
 */
class ChatViewModel(
    private val repository: ChatRepository,
    val conversationId: String,
    private val media: AttachmentSource? = null,
) : ViewModel() {

    val state: StateFlow<ChatState> = combine(
        repository.conversations,
        repository.messages(conversationId),
        repository.users,
        repository.currentUser,
        repository.calls,
    ) { conversations, messages, users, me, calls ->
        val timeline = TimelineItem.merge(messages, calls.filter { it.conversationId == conversationId })
        ChatState(conversations.firstOrNull { it.id == conversationId }, messages, users, me?.id ?: "me", timeline)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatState())

    /** Draft text, kept in the ViewModel so it survives rotation. */
    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()

    /** The message whose text is in the composer to be changed, or null when writing a new one. */
    private val _editing = MutableStateFlow<Message?>(null)
    val editing: StateFlow<Message?> = _editing.asStateFlow()
    private var draftBeforeEdit = ""

    /** Fires when editing, recalling or deleting did not reach the server. */
    private val _failures = Channel<Unit>(Channel.CONFLATED)
    val failures: Flow<Unit> = _failures.receiveAsFlow()

    private var attachmentSeed = 0

    /** Seconds recorded so far, or null when not recording. Lives here so rotation does not stop a recording. */
    private val _recording = MutableStateFlow<Int?>(null)
    val recording: StateFlow<Int?> = _recording.asStateFlow()
    private var recordingTicker: Job? = null

    val hasRealMedia: Boolean get() = media != null

    fun onDraft(value: String) {
        if (value.isNotEmpty() && value.length > _draft.value.length) repository.notifyTyping(conversationId)
        _draft.value = value
    }

    fun sendText() {
        val text = _draft.value.trim()
        if (text.isEmpty()) return
        val edited = _editing.value
        if (edited != null) return saveEdit(edited, text)
        _draft.value = ""
        send(MessageBody.Text(text))
    }

    /** Puts the text of [message] in the composer. What was being written comes back afterwards. */
    fun startEdit(message: Message) {
        val text = (message.body as? MessageBody.Text)?.text ?: return
        if (_editing.value == null) draftBeforeEdit = _draft.value
        _draft.value = text
        _editing.value = message
    }

    fun cancelEdit() {
        if (_editing.value == null) return
        _draft.value = draftBeforeEdit
        _editing.value = null
    }

    /** Stays in editing mode until the server has the new text, so nothing typed is lost when that fails. */
    private fun saveEdit(message: Message, text: String) {
        if (text == (message.body as? MessageBody.Text)?.text) return cancelEdit()
        act {
            repository.editMessage(conversationId, message.id, text)
            if (_editing.value?.id == message.id) cancelEdit()
        }
    }

    /** Takes a message back for everyone. */
    fun recall(messageId: String) = act {
        repository.recallMessage(conversationId, messageId)
        if (_editing.value?.id == messageId) cancelEdit()
    }

    /** Deletes a message for the current user only. */
    fun delete(messageId: String) = act {
        repository.deleteMessage(conversationId, messageId)
        if (_editing.value?.id == messageId) cancelEdit()
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch { runCatching { block() }.onFailure { _failures.trySend(Unit) } }
    }

    /** Photos from the Photo Picker or the camera. Each becomes a message of its own, in this order. */
    fun sendPhotoUris(uris: List<String>) {
        viewModelScope.launch {
            // Preparing a photo takes a moment, so each one shows up as soon as it is ready.
            for (uri in uris) {
                val photo = media?.photo(uri) ?: continue
                launch { repository.sendAttachment(conversationId, photo) }
            }
        }
    }

    /** A document picked with the Storage Access Framework. */
    fun sendFileUri(uri: String) = sendAttachment { media?.file(uri) }

    fun newCameraUri(): String? = media?.newCameraUri()

    /** Starts recording, or stops and sends when already recording. */
    fun toggleRecording() {
        val source = media ?: return sendVoice()
        if (_recording.value != null) {
            stopRecording(send = true)
            return
        }
        if (!source.startRecording()) return
        _recording.value = 0
        recordingTicker = viewModelScope.launch {
            while (true) {
                delay(1000)
                _recording.update { it?.plus(1) }
            }
        }
    }

    fun cancelRecording() = stopRecording(send = false)

    private fun stopRecording(send: Boolean) {
        recordingTicker?.cancel()
        _recording.value = null
        val source = media ?: return
        if (!send) {
            source.cancelRecording()
            return
        }
        sendAttachment { source.stopRecording() }
    }

    private fun sendAttachment(load: suspend () -> Attachment?) {
        viewModelScope.launch {
            val attachment = load() ?: return@launch
            repository.sendAttachment(conversationId, attachment)
        }
    }

    override fun onCleared() {
        media?.cancelRecording()
    }

    // Simulated attachments, used by unit tests (no media source).
    fun sendPhoto() = send(MessageBody.Photo(hue = (attachmentSeed++ * 67f + 30f) % 360f, aspect = listOf(1.3f, 0.8f, 1f)[attachmentSeed % 3]))

    fun sendFile() = send(MessageBody.FileDoc(listOf("bao-cao-do-an.docx", "slide-demo.pptx", "app-release.apk")[attachmentSeed++ % 3], 1_840_000L + attachmentSeed * 312_000L))

    fun sendVoice() = send(MessageBody.Voice(seconds = 6 + (attachmentSeed++ * 7) % 40))

    private fun send(body: MessageBody) {
        viewModelScope.launch { repository.send(conversationId, body) }
    }

    /** Incoming messages count as read while the chat is open. */
    fun markRead() = repository.markRead(conversationId)

    fun togglePin() = repository.togglePin(conversationId)

    /** Sends a failed message again (tap on "not sent"). */
    fun retry(messageId: String) = repository.retry(conversationId, messageId)
}
