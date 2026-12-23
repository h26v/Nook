package vn.ltdd.nook.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** JSON settings matching the back end: camelCase fields, sealed bodies tagged with `type`. */
val ApiJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    classDiscriminator = "type"
}

// Wire shapes from the API contract (docs/HANDOFF.md). Kept separate from the UI models in data/Models.kt.

@Serializable
data class UserDto(
    val id: String,
    val name: String,
    /** Empty when the server keeps it private from us (someone we did not find by phone number). */
    val phone: String = "",
    val bio: String = "",
    val avatarUrl: String? = null,
    val online: Boolean = false,
    val username: String = "",
)

@Serializable
data class ConversationDto(
    val id: String,
    val isGroup: Boolean,
    val title: String = "",
    val memberIds: List<String>,
    val pinned: Boolean = false,
    val unread: Int = 0,
    val lastMessage: MessageDto? = null,
    val createdAt: Long = 0,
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
    val status: String,
    val body: MessageBodyDto,
    val editedAt: Long? = null,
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
data class CallLogDto(val id: String, val conversationId: String, val direction: String, val video: Boolean, val at: Long, val durationSec: Int, val answered: Boolean = true)

@Serializable data class SignUpRequest(val name: String, val phone: String, val password: String, val username: String? = null)
@Serializable data class SignInRequest(val phone: String, val password: String)
@Serializable data class RefreshRequest(val refreshToken: String)
@Serializable data class AuthResponse(val accessToken: String, val refreshToken: String, val user: UserDto)
@Serializable data class TokenPair(val accessToken: String, val refreshToken: String)
@Serializable data class UpdateProfileRequest(val name: String? = null, val bio: String? = null, val username: String? = null)
@Serializable data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)
@Serializable data class AskFriendRequest(val userId: String, val phone: String? = null)
/** [relation] is "friend", "incoming", "outgoing" or "none". Also pushed as `friend.updated`. */
@Serializable data class FriendDto(val user: UserDto, val relation: String, val at: Long = 0)
@Serializable data class DirectRequest(val userId: String, val phone: String? = null)
@Serializable data class GroupRequest(val title: String, val memberIds: List<String>)
@Serializable data class MembersRequest(val memberIds: List<String>)
/** Null leaves a field alone; an empty [avatarUrl] removes the photo. */
@Serializable data class UpdateGroupRequest(val title: String? = null, val avatarUrl: String? = null)
@Serializable data class EditMessageRequest(val text: String)
@Serializable data class SendMessageRequest(val clientId: String, val body: MessageBodyDto)
@Serializable data class ReadRequest(val upToMessageId: String)
@Serializable data class PinRequest(val pinned: Boolean)
@Serializable data class UploadRequest(val fileName: String, val mimeType: String, val sizeBytes: Long)
@Serializable data class UploadResponse(val uploadUrl: String, val fileUrl: String)
@Serializable data class ErrorResponse(val error: String)

// WebSocket frames: {type, data}

@Serializable data class Frame(val type: String, val data: JsonElement)
@Serializable data class StatusEvent(val messageId: String, val conversationId: String, val status: String)
@Serializable data class ConversationRemovedEvent(val conversationId: String)
@Serializable data class MessageHiddenEvent(val messageId: String, val conversationId: String)
@Serializable data class TypingEvent(val conversationId: String, val userId: String = "")
@Serializable data class PresenceEvent(val userId: String, val online: Boolean)
@Serializable data class CallOfferEvent(val callId: String, val conversationId: String, val video: Boolean, val sdp: String, val fromUserId: String = "", val toUserId: String = "")
@Serializable data class IceCandidateDto(val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String)
@Serializable data class CallIceEvent(val callId: String, val candidate: IceCandidateDto, val fromUserId: String = "", val toUserId: String = "")
@Serializable data class CallEndEvent(val callId: String, val reason: String, val fromUserId: String = "")

// Group calls. Offers, answers and candidates reuse the events above with `toUserId` set.
@Serializable data class CallJoinEvent(val callId: String, val conversationId: String, val video: Boolean, val rejoin: Boolean = false)
@Serializable data class CallRingEvent(val callId: String, val conversationId: String, val video: Boolean, val fromUserId: String)
@Serializable data class CallParticipantsEvent(val callId: String, val requestId: String, val conversationId: String, val video: Boolean, val userIds: List<String>)
@Serializable data class CallMemberEvent(val callId: String, val userId: String = "")

@Serializable data class IceServerDto(val urls: List<String>, val username: String? = null, val credential: String? = null)
@Serializable data class IceServersResponse(val iceServers: List<IceServerDto>)
