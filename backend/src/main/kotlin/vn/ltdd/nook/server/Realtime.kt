package vn.ltdd.nook.server

import io.ktor.websocket.Frame as WsFrame
import io.ktor.websocket.WebSocketSession
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Keeps the open WebSocket sessions of every user (one user may be connected from several devices). */
class Hub {
    private val sessions = ConcurrentHashMap<UUID, MutableSet<WebSocketSession>>()

    fun isOnline(userId: UUID): Boolean = sessions[userId]?.isNotEmpty() == true

    /** @return true if this is the user's first open session (they just came online). */
    fun join(userId: UUID, session: WebSocketSession): Boolean {
        val set = sessions.computeIfAbsent(userId) { ConcurrentHashMap.newKeySet() }
        val first = set.isEmpty()
        set.add(session)
        return first
    }

    /** @return true if that was the user's last session (they went offline). */
    fun leave(userId: UUID, session: WebSocketSession): Boolean {
        val set = sessions[userId] ?: return false
        set.remove(session)
        if (set.isEmpty()) sessions.remove(userId, set)
        return set.isEmpty()
    }

    suspend fun <T> send(userIds: Collection<UUID>, type: String, serializer: KSerializer<T>, data: T) {
        val text = NookJson.encodeToString(Frame.serializer(), Frame(type, NookJson.encodeToJsonElement(serializer, data)))
        for (id in userIds) {
            sessions[id]?.forEach { session -> runCatching { session.send(WsFrame.Text(text)) } }
        }
    }
}

/**
 * Handles frames sent by clients over `/ws` and pushes events to the other members.
 * Call signaling (`call.*`) is relayed as-is; the server only records the call for the call history.
 */
class Realtime(private val service: ChatService, val hub: Hub) {
    private val log = LoggerFactory.getLogger(Realtime::class.java)

    suspend fun messageCreated(message: MessageDto) {
        val members = service.memberIds(UUID.fromString(message.conversationId))
        hub.send(members, "message.new", MessageDto.serializer(), message)
    }

    suspend fun messagesSeen(seen: List<MessageDto>) {
    /** A group was created or got new members. Every member gets their own view of it (unread, pinned). */
    suspend fun conversationUpdated(conversationId: UUID) {
        for (member in service.memberIds(conversationId)) {
            hub.send(listOf(member), "conversation.updated", ConversationDto.serializer(), service.conversation(conversationId, member))
        }
    }

        for (m in seen) {
            hub.send(listOf(UUID.fromString(m.senderId)), "message.status", StatusEvent.serializer(), StatusEvent(m.id, m.conversationId, "seen"))
        }
    }

    suspend fun presenceChanged(userId: UUID, online: Boolean) {
        val audience = service.knownUsers(userId).map { UUID.fromString(it.id) }.filter { it != userId }
        hub.send(audience, "presence", PresenceEvent.serializer(), PresenceEvent(userId.toString(), online))
    }

    /** Processes one client frame. Bad frames are logged and ignored so one mistake does not drop the socket. */
    suspend fun handle(userId: UUID, text: String) {
        try {
            val frame = NookJson.decodeFromString(Frame.serializer(), text)
            when (frame.type) {
                "typing" -> {
                    val e = frame.decode(TypingEvent.serializer())
                    val conv = UUID.fromString(e.conversationId)
                    val others = othersIn(conv, userId) ?: return
                    hub.send(others, "typing", TypingEvent.serializer(), TypingEvent(e.conversationId, userId.toString()))
                }
                "read" -> {
                    val e = frame.decode(ReadEvent.serializer())
                    messagesSeen(service.markRead(UUID.fromString(e.conversationId), userId, e.upToMessageId.toLong()))
                }
                "call.offer" -> {
                    val e = frame.decode(CallOfferEvent.serializer())
                    val conv = UUID.fromString(e.conversationId)
                    val others = othersIn(conv, userId) ?: return
                    service.startCall(e.callId, conv, userId, e.video)
                    hub.send(others, "call.offer", CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.answer" -> {
                    val e = frame.decode(CallOfferEvent.serializer())
                    val others = callPeers(e.callId, userId) ?: return
                    service.answerCall(e.callId)
                    hub.send(others, "call.answer", CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.ice" -> {
                    val e = frame.decode(CallIceEvent.serializer())
                    val others = callPeers(e.callId, userId) ?: return
                    hub.send(others, "call.ice", CallIceEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.end" -> {
                    val e = frame.decode(CallEndEvent.serializer())
                    val others = callPeers(e.callId, userId) ?: return
                    service.endCall(e.callId, e.reason)
                    hub.send(others, "call.end", CallEndEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                else -> log.debug("Ignoring unknown frame type {}", frame.type)
            }
        } catch (e: ApiException) {
            log.debug("Rejected frame from {}: {}", userId, e.code)
        } catch (e: Exception) {
            log.warn("Bad frame from {}: {}", userId, e.message)
        }
    }

    /** Other members of the conversation, or null if [userId] is not a member. */
    private suspend fun othersIn(conversationId: UUID, userId: UUID): List<UUID>? {
        val members = service.memberIds(conversationId)
        if (userId !in members) return null
        return members - userId
    }

    private suspend fun callPeers(callId: String, userId: UUID): List<UUID>? {
        val conv = service.callConversation(callId) ?: return null
        return othersIn(conv, userId)
    }

    private fun <T> Frame.decode(serializer: KSerializer<T>): T = NookJson.decodeFromJsonElement(serializer, data)
}
