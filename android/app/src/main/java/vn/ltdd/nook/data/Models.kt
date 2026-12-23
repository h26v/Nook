package vn.ltdd.nook.data

import kotlinx.serialization.Serializable

/** Serializable so the signed-in user can be cached on the device (see [ProfileStore]). */
@Serializable
data class User(
    val id: String,
    val name: String,
    /** Phone number in E.164 format, e.g. +84901234567. Empty for people found by username, whose number stays private. */
    val phone: String,
    val bio: String = "",
    /** Hue (0..360) used to generate avatar colors when there is no profile photo. */
    val hue: Float,
    val online: Boolean = false,
    val avatarUrl: String? = null,
    /** Unique handle without the "@", see [Usernames]. */
    val username: String = "",
) {
    val initials: String
        get() = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .let { parts -> if (parts.size >= 2) "${parts[parts.size - 2].first()}${parts.last().first()}" else parts.firstOrNull()?.take(2) ?: "?" }
            .uppercase()

    /** Short name: Vietnamese given names come last ("Nguyễn Minh Anh" -> "Anh"). */
    val shortName: String get() = name.trim().split(Regex("\\s+")).last()
}

/** What someone is to the current user. */
enum class Relation {
    None,

    /** We asked them, and they have not answered yet. */
    Outgoing,

    /** They asked us. */
    Incoming,
    Friend,
}

/** A friend request nobody has answered yet: sent by [userId] when [incoming], otherwise sent to them. */
data class FriendRequest(val userId: String, val incoming: Boolean, val sentAt: Long)

/** Something about friends worth a notification. */
sealed interface FriendNews {
    val user: User

    /** [user] sent us a request. */
    data class Requested(override val user: User) : FriendNews

    /** [user] accepted the request we sent. */
    data class Accepted(override val user: User) : FriendNews
}

/**
 * Message content. Attachments carry a [url] once they are uploaded (or a local content:// uri in the fake
 * back end); without one the UI draws a generated placeholder, which is how the seeded demo data looks.
 */
sealed interface MessageBody {
    data class Text(val text: String) : MessageBody
    data class Photo(val hue: Float, val aspect: Float = 1.25f, val caption: String = "", val url: String? = null) : MessageBody
    data class FileDoc(val fileName: String, val sizeBytes: Long, val url: String? = null) : MessageBody
    data class Voice(val seconds: Int, val url: String? = null) : MessageBody

    /** Taken back by the sender; nobody has the content any more. */
    data object Recalled : MessageBody
}

/** [Failed] means the server never got the message (no network, upload error). */
enum class MessageStatus { Sending, Sent, Seen, Failed }

/** A file picked or recorded on the device, waiting to be uploaded and sent. */
data class Attachment(
    val kind: Kind,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** content:// or file:// uri of the local copy, shown while uploading. */
    val localUri: String,
    val width: Int = 0,
    val height: Int = 0,
    val seconds: Int = 0,
    /** Reads the bytes to upload. */
    val read: suspend () -> ByteArray,
) {
    enum class Kind { Photo, File, Voice }

    /** The body shown for this attachment, pointing at [url] (local or uploaded). */
    fun toBody(url: String): MessageBody = when (kind) {
        Kind.Photo -> MessageBody.Photo(
            hue = (fileName.hashCode() and 0x7fffffff) % 360f,
            aspect = if (width > 0 && height > 0) width.toFloat() / height else 1.25f,
            url = url,
        )
        Kind.File -> MessageBody.FileDoc(fileName, sizeBytes, url)
        Kind.Voice -> MessageBody.Voice(seconds, url)
    }
}

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val body: MessageBody,
    val sentAt: Long,
    val status: MessageStatus = MessageStatus.Sent,
    val edited: Boolean = false,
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
    /** Epoch millis; orders conversations that have no messages yet. 0 when unknown. */
    val createdAt: Long = 0,
    /** Groups only. Without a photo the members' portraits are shown. */
    val avatarUrl: String? = null,
    /** Groups only: the member who may remove others. */
    val ownerId: String? = null,
) {
    /** Most recent activity, used to order the inbox: the last message, else when the chat was created. */
    val activityAt: Long get() = lastMessage?.sentAt ?: createdAt.takeIf { it > 0 } ?: Long.MAX_VALUE
}

enum class CallDirection { Incoming, Outgoing, Missed, Declined }

data class CallLog(
    val id: String,
    val conversationId: String,
    val direction: CallDirection,
    val video: Boolean,
    val at: Long,
    val durationSec: Int,
    /** Whether anyone picked up. Tells a call nobody answered from a very short one. */
    val answered: Boolean = true,
) {
    val unansweredByOthers: Boolean get() = direction == CallDirection.Outgoing && !answered
}
