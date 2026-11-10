package vn.ltdd.nook.data

data class User(
    val id: String,
    val name: String,
    /** Phone number in E.164 format, e.g. +84901234567. */
    val phone: String,
    val bio: String = "",
    /** Hue (0..360) used to generate avatar colors when there is no profile photo. */
    val hue: Float,
    val online: Boolean = false,
) {
    val initials: String
        get() = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .let { parts -> if (parts.size >= 2) "${parts[parts.size - 2].first()}${parts.last().first()}" else parts.firstOrNull()?.take(2) ?: "?" }
            .uppercase()

    /** Short name: Vietnamese given names come last ("Nguyễn Minh Anh" -> "Anh"). */
    val shortName: String get() = name.trim().split(Regex("\\s+")).last()
}

sealed interface MessageBody {
    data class Text(val text: String) : MessageBody
    data class Photo(val hue: Float, val aspect: Float = 1.25f, val caption: String = "") : MessageBody
    data class FileDoc(val fileName: String, val sizeBytes: Long) : MessageBody
    data class Voice(val seconds: Int) : MessageBody
}

enum class MessageStatus { Sending, Sent, Seen }

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val body: MessageBody,
    val sentAt: Long,
    val status: MessageStatus = MessageStatus.Sent,
)

data class Conversation(
    val id: String,
    val memberIds: List<String>,
    val isGroup: Boolean,
    /** Group title; empty for direct chats, which show the other person's name. */
    val title: String = "",
    val pinned: Boolean = false,
    val unread: Int = 0,
    val lastMessage: Message? = null,
    val typingUserId: String? = null,
    val hue: Float = 20f,
)

enum class CallDirection { Incoming, Outgoing, Missed }

data class CallLog(
    val id: String,
    val conversationId: String,
    val direction: CallDirection,
    val video: Boolean,
    val at: Long,
    val durationSec: Int,
)
