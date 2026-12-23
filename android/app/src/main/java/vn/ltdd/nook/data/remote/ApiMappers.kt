package vn.ltdd.nook.data.remote

import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallLog
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.User

/** Converts between wire DTOs and the UI models. Pure functions, covered by unit tests. */
object ApiMappers {
    /** Stable avatar color per id, since the server does not store one. */
    fun hueOf(id: String): Float = (id.hashCode() and 0x7fffffff) % 360f

    fun UserDto.toModel() = User(id = id, name = name, phone = phone, bio = bio, hue = hueOf(id), online = online, avatarUrl = avatarUrl, username = username)

    fun MessageDto.toModel(baseUrl: String) = Message(
        id = id,
        conversationId = conversationId,
        senderId = senderId,
        body = if (recalled) MessageBody.Recalled else body.toModel(baseUrl),
        sentAt = sentAt,
        status = statusOf(status),
        edited = editedAt != null,
    )

    fun statusOf(wire: String): MessageStatus = when (wire) {
        "seen" -> MessageStatus.Seen
        "sending" -> MessageStatus.Sending
        else -> MessageStatus.Sent
    }

    fun MessageBodyDto.toModel(baseUrl: String): MessageBody = when (this) {
        is MessageBodyDto.Text -> MessageBody.Text(text)
        is MessageBodyDto.Photo -> MessageBody.Photo(
            hue = hueOf(url),
            aspect = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.5f, 2f) else 1.25f,
            caption = caption,
            url = resolve(baseUrl, url),
        )
        is MessageBodyDto.File -> MessageBody.FileDoc(fileName, sizeBytes, resolve(baseUrl, url))
        is MessageBodyDto.Voice -> MessageBody.Voice(seconds, resolve(baseUrl, url))
    }

    /**
     * Body sent to the server. Placeholder attachments without a url (only the fake back end makes those)
     * cannot be sent and return null.
     */
    fun MessageBody.toDto(width: Int = 0, height: Int = 0): MessageBodyDto? = when (this) {
        is MessageBody.Text -> MessageBodyDto.Text(text)
        is MessageBody.Photo -> url?.let {
            val w = if (width > 0) width else 1000
            val h = if (height > 0) height else (1000 / aspect).toInt().coerceAtLeast(1)
            MessageBodyDto.Photo(it, w, h, caption)
        }
        is MessageBody.FileDoc -> url?.let { MessageBodyDto.File(it, fileName, sizeBytes) }
        is MessageBody.Voice -> url?.let { MessageBodyDto.Voice(it, seconds) }
        MessageBody.Recalled -> null
    }

    fun ConversationDto.toModel(baseUrl: String) = Conversation(
        id = id,
        memberIds = memberIds,
        isGroup = isGroup,
        title = title,
        pinned = pinned,
        unread = unread,
        lastMessage = lastMessage?.toModel(baseUrl),
        hue = hueOf(id),
        createdAt = createdAt,
        avatarUrl = avatarUrl?.let { resolve(baseUrl, it) },
        ownerId = ownerId,
    )

    fun CallLogDto.toModel() = CallLog(
        id = id,
        conversationId = conversationId,
        direction = when (direction) {
            "incoming" -> CallDirection.Incoming
            "missed" -> CallDirection.Missed
            "declined" -> CallDirection.Declined
            else -> CallDirection.Outgoing
        },
        video = video,
        at = at,
        durationSec = durationSec,
        answered = answered,
    )

    /** File URLs are absolute per the contract; a relative one is resolved against the server URL. */
    fun resolve(baseUrl: String, url: String): String =
        if (url.startsWith("http://") || url.startsWith("https://")) url else baseUrl.trimEnd('/') + "/" + url.trimStart('/')
}
