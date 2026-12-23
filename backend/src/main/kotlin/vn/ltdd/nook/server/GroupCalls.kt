package vn.ltdd.nook.server

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Who is in which group call right now. Phones connect to each other directly (a mesh), so the server only
 * keeps this list, tells people who joined or left, and passes signals between two participants.
 *
 * The list lives in memory. After a restart, phones that are still in a call send `call.join` with
 * `rejoin` and the list builds itself up again.
 */
class GroupCalls(private val maxParticipants: Int = MAX_PARTICIPANTS) {
    private class Call(val id: String, val conversationId: UUID, val video: Boolean) {
        val participants = linkedSetOf<UUID>()
        val declined = mutableSetOf<UUID>()
        var answered = false
    }

    sealed interface JoinResult {
        /** @property others everyone who was already in the call, in the order they joined. */
        data class Joined(val callId: String, val video: Boolean, val others: List<UUID>, val created: Boolean) : JoinResult
        data object Full : JoinResult
    }

    /** @property ended true when nobody is left (or nobody is left to wait for), so the call is over. */
    data class LeaveResult(val callId: String, val conversationId: UUID, val remaining: List<UUID>, val ended: Boolean, val answered: Boolean)

    private val mutex = Mutex()
    private val calls = mutableMapOf<String, Call>()

    /**
     * A conversation has at most one live call: joining with a new [callId] while one is running joins that one,
     * so two people who press "call" at the same moment end up together.
     */
    suspend fun join(callId: String, conversationId: UUID, userId: UUID, video: Boolean): JoinResult = mutex.withLock {
        val running = calls.values.firstOrNull { it.conversationId == conversationId }
        val call = running ?: Call(callId, conversationId, video).also { calls[callId] = it }
        if (userId !in call.participants && call.participants.size >= maxParticipants) return JoinResult.Full
        val others = call.participants - userId
        call.participants += userId
        call.declined -= userId
        if (others.isNotEmpty()) call.answered = true
        JoinResult.Joined(call.id, call.video, others.toList(), created = running == null)
    }

    /** @return null if [userId] was not in the call. */
    suspend fun leave(callId: String, userId: UUID): LeaveResult? = mutex.withLock {
        val call = calls[callId] ?: return null
        if (!call.participants.remove(userId)) return null
        finish(call, ended = call.participants.isEmpty())
    }

    /**
     * Someone who is not in the call turned it down.
     * @param members everyone in the conversation: once all the others declined, the lone caller stops ringing.
     */
    suspend fun decline(callId: String, userId: UUID, members: Collection<UUID>): LeaveResult? = mutex.withLock {
        val call = calls[callId] ?: return null
        if (userId in call.participants || userId !in members) return null
        call.declined += userId
        val stillRinging = members.any { it !in call.participants && it !in call.declined }
        finish(call, ended = call.participants.size == 1 && !call.answered && !stillRinging)
    }

    private fun finish(call: Call, ended: Boolean): LeaveResult {
        if (ended) calls.remove(call.id)
        return LeaveResult(call.id, call.conversationId, call.participants.toList(), ended, call.answered)
    }

    /** Forgets a call that could not be started. */
    suspend fun discard(callId: String) {
        mutex.withLock { calls.remove(callId) }
    }

    /** Signals may only travel between two people who are both in the call. */
    suspend fun areConnected(callId: String, a: UUID, b: UUID): Boolean = mutex.withLock {
        calls[callId]?.participants?.let { a in it && b in it } == true
    }

    /** The live call of a conversation, if there is one. */
    suspend fun callIn(conversationId: UUID): String? = mutex.withLock { calls.values.firstOrNull { it.conversationId == conversationId }?.id }

    suspend fun callsOf(userId: UUID): List<String> = mutex.withLock {
        calls.values.filter { userId in it.participants }.map { it.id }
    }

    companion object {
        /** Every phone sends its video to every other phone, so the group size is limited by upload speed. */
        const val MAX_PARTICIPANTS = 6
    }
}
