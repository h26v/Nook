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

    /** @param except a session to leave out, e.g. the phone that caused the event. */
    suspend fun <T> send(userIds: Collection<UUID>, type: String, serializer: KSerializer<T>, data: T, except: WebSocketSession? = null) {
        val text = NookJson.encodeToString(Frame.serializer(), Frame(type, NookJson.encodeToJsonElement(serializer, data)))
        for (id in userIds) {
            sessions[id]?.filter { it !== except }?.forEach { session -> runCatching { session.send(WsFrame.Text(text)) } }
        }
    }
}

/**
 * Handles frames sent by clients over `/ws` and pushes events to the other members.
 * One-to-one call signaling is relayed as-is; the server only records the call for the call history.
 * For group calls the server also keeps the list of participants ([GroupCalls]).
 */
class Realtime(private val service: ChatService, val hub: Hub, private val groupCalls: GroupCalls = GroupCalls()) {
    private val log = LoggerFactory.getLogger(Realtime::class.java)

    suspend fun messageCreated(message: MessageDto) {
        val members = service.memberIds(UUID.fromString(message.conversationId))
        hub.send(members, "message.new", MessageDto.serializer(), message)
    }

    /** A group was created or changed (members, name, photo). Every member gets their own view of it (unread, pinned). */
    suspend fun conversationUpdated(conversationId: UUID) {
        for (member in service.memberIds(conversationId)) {
            hub.send(listOf(member), "conversation.updated", ConversationDto.serializer(), service.conversation(conversationId, member))
        }
    }

    /**
     * [userId] left the group or was removed from it: their phones drop it, and a call they were in or that is
     * still ringing there stops.
     */
    suspend fun memberRemoved(conversationId: UUID, userId: UUID) {
        groupCalls.callIn(conversationId)?.let { callId ->
            leaveCall(callId, userId)
            endFor(listOf(userId), callId, "removed")
        }
        hub.send(listOf(userId), "conversation.removed", ConversationRemovedEvent.serializer(), ConversationRemovedEvent(conversationId.toString()))
        conversationUpdated(conversationId)
    }

    /** A friend request was sent, answered or taken back, or a friendship ended. Each side gets its own view. */
    suspend fun friendChanged(a: UUID, b: UUID) {
        for ((viewer, other) in listOf(a to b, b to a)) {
            hub.send(listOf(viewer), "friend.updated", FriendDto.serializer(), service.friend(viewer, other))
        }
    }

    /** A message was edited or recalled. */
    suspend fun messageChanged(message: MessageDto) =
        hub.send(service.memberIds(UUID.fromString(message.conversationId)), "message.updated", MessageDto.serializer(), message)

    suspend fun messageHidden(conversationId: UUID, messageId: Long, userId: UUID) =
        hub.send(listOf(userId), "message.hidden", MessageHiddenEvent.serializer(), MessageHiddenEvent(messageId.toString(), conversationId.toString()))

    suspend fun messagesSeen(seen: List<MessageDto>) {
        for (m in seen) {
            hub.send(listOf(UUID.fromString(m.senderId)), "message.status", StatusEvent.serializer(), StatusEvent(m.id, m.conversationId, "seen"))
        }
    }

    suspend fun presenceChanged(userId: UUID, online: Boolean) {
        val audience = service.knownUsers(userId).map { UUID.fromString(it.id) }.filter { it != userId }
        hub.send(audience, "presence", PresenceEvent.serializer(), PresenceEvent(userId.toString(), online))
    }

    /** Processes one client frame. Bad frames are logged and ignored so one mistake does not drop the socket. */
    suspend fun handle(userId: UUID, text: String, session: WebSocketSession) {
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
                    if (e.toUserId.isNotEmpty()) return toParticipant(e.callId, userId, e.toUserId, frame.type, CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                    val conv = UUID.fromString(e.conversationId)
                    val others = othersIn(conv, userId) ?: return
                    // One offer cannot be answered by several phones: groups use call.join.
                    if (service.isGroup(conv)) return
                    service.startCall(e.callId, conv, userId, e.video)
                    hub.send(others, "call.offer", CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.answer" -> {
                    val e = frame.decode(CallOfferEvent.serializer())
                    if (e.toUserId.isNotEmpty()) return toParticipant(e.callId, userId, e.toUserId, frame.type, CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                    val others = callPeers(e.callId, userId) ?: return
                    service.answerCall(e.callId)
                    hub.send(others, "call.answer", CallOfferEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.ice" -> {
                    val e = frame.decode(CallIceEvent.serializer())
                    if (e.toUserId.isNotEmpty()) return toParticipant(e.callId, userId, e.toUserId, frame.type, CallIceEvent.serializer(), e.copy(fromUserId = userId.toString()))
                    val others = callPeers(e.callId, userId) ?: return
                    hub.send(others, "call.ice", CallIceEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.end" -> {
                    val e = frame.decode(CallEndEvent.serializer())
                    val conv = service.callConversation(e.callId) ?: return
                    val others = othersIn(conv, userId) ?: return
                    // One member cannot end a group call for the others; they send call.leave or call.decline.
                    if (service.isGroup(conv)) return
                    service.endCall(e.callId, e.reason)
                    hub.send(others, "call.end", CallEndEvent.serializer(), e.copy(fromUserId = userId.toString()))
                }
                "call.join" -> joinCall(userId, frame.decode(CallJoinEvent.serializer()), session)
                "call.leave" -> leaveCall(frame.decode(CallMemberEvent.serializer()).callId, userId)
                "call.decline" -> declineCall(frame.decode(CallMemberEvent.serializer()).callId, userId)
                else -> log.debug("Ignoring unknown frame type {}", frame.type)
            }
        } catch (e: ApiException) {
            log.debug("Rejected frame from {}: {}", userId, e.code)
        } catch (e: Exception) {
            log.warn("Bad frame from {}: {}", userId, e.message)
        }
    }

    // ---------------------------------------------------------------- group calls

    private suspend fun joinCall(userId: UUID, e: CallJoinEvent, session: WebSocketSession) {
        val conv = UUID.fromString(e.conversationId)
        val others = othersIn(conv, userId) ?: return
        if (!service.isGroup(conv)) return
        val call = when (val result = groupCalls.join(e.callId, conv, userId, e.video)) {
            GroupCalls.JoinResult.Full -> return endFor(listOf(userId), e.callId, "full")
            is GroupCalls.JoinResult.Joined -> result
        }
        if (call.created && !service.startGroupCall(call.callId, conv, userId, call.video)) {
            groupCalls.discard(call.callId)
            return endFor(listOf(userId), e.callId, "ended")
        }
        service.joinGroupCall(call.callId, userId)
        if (call.others.isNotEmpty()) service.answerCall(call.callId)

        // The newcomer sends an offer to everyone on this list; the people already there wait for it.
        val present = CallParticipantsEvent(call.callId, e.callId, e.conversationId, call.video, call.others.map(UUID::toString))
        hub.send(listOf(userId), "call.participants", CallParticipantsEvent.serializer(), present)
        // The joiner's other phones are told too: one that rings stops, and one that was in the call hands it over.
        hub.send(call.others + userId, "call.joined", CallMemberEvent.serializer(), CallMemberEvent(call.callId, userId.toString()), except = session)
        if (call.created && !e.rejoin) {
            hub.send(others, "call.ring", CallRingEvent.serializer(), CallRingEvent(call.callId, e.conversationId, call.video, userId.toString()))
        }
    }

    private suspend fun leaveCall(callId: String, userId: UUID) {
        val left = groupCalls.leave(callId, userId) ?: return
        service.leaveGroupCall(callId, userId)
        hub.send(left.remaining, "call.left", CallMemberEvent.serializer(), CallMemberEvent(callId, userId.toString()))
        if (left.ended) endGroupCall(left, if (left.answered) "hangup" else "cancelled")
    }

    private suspend fun declineCall(callId: String, userId: UUID) {
        val conv = service.callConversation(callId) ?: return
        val declined = groupCalls.decline(callId, userId, service.memberIds(conv)) ?: return
        service.declineGroupCall(callId, userId)
        // Stops the ringing on their other phones.
        endFor(listOf(userId), callId, "declined")
        if (declined.ended) {
            declined.remaining.forEach { service.leaveGroupCall(callId, it) }
            endGroupCall(declined, "declined")
        }
    }

    /** Someone lost their connection for good: leave whatever call they were in. */
    suspend fun leaveAllCalls(userId: UUID) = groupCalls.callsOf(userId).forEach { leaveCall(it, userId) }

    private suspend fun endGroupCall(call: GroupCalls.LeaveResult, reason: String) {
        service.endCall(call.callId, reason)
        // Everyone, not just participants: phones that are still ringing must stop.
        endFor(service.memberIds(call.conversationId), call.callId, reason)
    }

    private suspend fun endFor(userIds: List<UUID>, callId: String, reason: String) =
        hub.send(userIds, "call.end", CallEndEvent.serializer(), CallEndEvent(callId, reason))

    private suspend fun <T> toParticipant(callId: String, from: UUID, to: String, type: String, serializer: KSerializer<T>, data: T) {
        val target = UUID.fromString(to)
        if (groupCalls.areConnected(callId, from, target)) hub.send(listOf(target), type, serializer, data)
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
