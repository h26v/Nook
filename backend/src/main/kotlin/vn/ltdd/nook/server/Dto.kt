package vn.ltdd.nook.server

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** JSON settings shared by REST and WebSocket. Sealed classes use a `type` discriminator. */
val NookJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    classDiscriminator = "type"
}

// ---- Shapes from the API contract (docs/HANDOFF.md). They mirror android/.../data/Models.kt. ----

@Serializable
data class UserDto(
    val id: String,
    val name: String,
    /** Empty unless it is the requesting user's own number or one they already know (they found the person by it). */
    val phone: String,
    val bio: String,
    val avatarUrl: String? = null,
    val online: Boolean,
    /** Without the leading "@". */
    val username: String = "",
)

@Serializable
data class ConversationDto(
    val id: String,
    val isGroup: Boolean,
    val title: String,
    val memberIds: List<String>,
    val pinned: Boolean,
    val unread: Int,
    val lastMessage: MessageDto? = null,
    /** Epoch millis; lets clients order chats that have no messages yet. */
    val createdAt: Long = 0,
    /** Groups only: the photo, and the one member who may remove others. */
    val avatarUrl: String? = null,
    val ownerId: String? = null,
)

@Serializable
data class MessageDto(
    val id: String,
    val clientId: String,
    val conversationId: String,
    val senderId: String,
    val sentAt: Long,
    /** "sent" or "seen" ("sending" only exists on the device). */
    val status: String,
    val body: MessageBodyDto,
    val editedAt: Long? = null,
    /** Taken back by the sender for everyone; [body] is then an empty text. */
    val recalled: Boolean = false,
)

@Serializable
sealed interface MessageBodyDto {
    @Serializable @SerialName("text")
    data class Text(val text: String) : MessageBodyDto

    @Serializable @SerialName("photo")
    data class Photo(val url: String, val width: Int, val height: Int, val caption: String = "") : MessageBodyDto

    @Serializable @SerialName("file")
    data class File(val url: String, val fileName: String, val sizeBytes: Long) : MessageBodyDto

    @Serializable @SerialName("voice")
    data class Voice(val url: String, val seconds: Int) : MessageBodyDto
}

@Serializable
data class CallLogDto(
    val id: String,
    val conversationId: String,
    /** "incoming", "outgoing", "missed" or "declined", from the requesting user's point of view. */
    val direction: String,
    val video: Boolean,
    val at: Long,
    val durationSec: Int,
    /** Whether anyone picked up; an unanswered call also has a duration of 0. */
    val answered: Boolean,
)

/** How someone stands to the reader. */
@Serializable
data class FriendDto(
    val user: UserDto,
    /** "friend", "incoming" (they asked the reader), "outgoing" (the reader asked them) or "none". */
    val relation: String,
    /** When the request was sent or the friendship began; 0 for "none". */
    val at: Long = 0,
)

// ---- Requests and responses ----

@Serializable data class SignUpRequest(val name: String, val phone: String, val password: String, val username: String? = null)
@Serializable data class SignInRequest(val phone: String, val password: String)
@Serializable data class RefreshRequest(val refreshToken: String)
@Serializable data class AuthResponse(val accessToken: String, val refreshToken: String, val user: UserDto)
@Serializable data class TokenPair(val accessToken: String, val refreshToken: String)
@Serializable data class UpdateProfileRequest(val name: String? = null, val bio: String? = null, val username: String? = null)
@Serializable data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)
/** [phone] is the number this person was found by, if any; it then stays visible to the sender. */
@Serializable data class FriendRequest(val userId: String, val phone: String? = null)
@Serializable data class DirectRequest(val userId: String, val phone: String? = null)
@Serializable data class GroupRequest(val title: String, val memberIds: List<String>)
@Serializable data class AddMembersRequest(val memberIds: List<String>)
/** Fields left out stay as they are; an empty [avatarUrl] removes the photo. */
@Serializable data class UpdateGroupRequest(val title: String? = null, val avatarUrl: String? = null)
@Serializable data class EditMessageRequest(val text: String)
@Serializable data class SendMessageRequest(val clientId: String, val body: MessageBodyDto)
@Serializable data class ReadRequest(val upToMessageId: String)
@Serializable data class PinRequest(val pinned: Boolean)
@Serializable data class UploadRequest(val fileName: String, val mimeType: String, val sizeBytes: Long)
@Serializable data class UploadResponse(val uploadUrl: String, val fileUrl: String)
/** The newest Android app. [path] is relative to the server, so it works for every address the app uses. */
@Serializable data class AppReleaseDto(val versionCode: Int, val versionName: String, val path: String, val sha256: String, val sizeBytes: Long)
@Serializable data class ErrorResponse(val error: String)

/** One entry of WebRTC's `iceServers`. TURN entries carry short-lived credentials. */
@Serializable data class IceServerDto(val urls: List<String>, val username: String? = null, val credential: String? = null)
@Serializable data class IceServersResponse(val iceServers: List<IceServerDto>)

// ---- WebSocket frames: {type, data} ----

@Serializable data class Frame(val type: String, val data: JsonElement)

@Serializable data class StatusEvent(val messageId: String, val conversationId: String, val status: String)
/** The user is no longer in this conversation. */
@Serializable data class ConversationRemovedEvent(val conversationId: String)
/** Sent to the other phones of someone who deleted a message for themselves. */
@Serializable data class MessageHiddenEvent(val messageId: String, val conversationId: String)
@Serializable data class TypingEvent(val conversationId: String, val userId: String = "")
@Serializable data class ReadEvent(val conversationId: String, val upToMessageId: String)
@Serializable data class PresenceEvent(val userId: String, val online: Boolean)
@Serializable data class CallOfferEvent(val callId: String, val conversationId: String, val video: Boolean, val sdp: String, val fromUserId: String = "", val toUserId: String = "")
@Serializable data class CallIceEvent(val callId: String, val candidate: IceCandidateDto, val fromUserId: String = "", val toUserId: String = "")
@Serializable data class CallEndEvent(val callId: String, val reason: String, val fromUserId: String = "")

// Group calls. Offers, answers and candidates reuse the events above with `toUserId` set.
@Serializable data class CallJoinEvent(val callId: String, val conversationId: String, val video: Boolean, val rejoin: Boolean = false)
@Serializable data class CallRingEvent(val callId: String, val conversationId: String, val video: Boolean, val fromUserId: String)
/** [requestId] is the callId from the `call.join` this answers; [callId] differs when a call was already running. */
@Serializable data class CallParticipantsEvent(val callId: String, val requestId: String, val conversationId: String, val video: Boolean, val userIds: List<String>)
@Serializable data class CallMemberEvent(val callId: String, val userId: String = "")

@Serializable data class IceCandidateDto(val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String)

/** Thrown by services and turned into an HTTP error by StatusPages. */
class ApiException(val status: Int, val code: String) : RuntimeException(code)
