package vn.ltdd.nook.data

/**
 * WebRTC signaling messages, relayed by the back end over the WebSocket (`call.*` events).
 *
 * A 1-1 call is an [Offer] that rings the other person, their [Answer], [Ice] both ways, and an [End].
 *
 * A group call is a mesh: every participant has a direct connection to every other one. You [Join], the back end
 * answers with the [Participants] who are already there, and you send each of them an offer. Those offers, answers
 * and candidates carry a [Offer.peerId] and never ring; ringing is a separate [Ring].
 */
sealed interface CallSignal {
    val callId: String

    /**
     * [fromUserId] is filled in by the server on incoming signals.
     * [peerId] is the other participant in a group call (the receiver when sending, the sender when receiving),
     * and empty in a 1-1 call.
     */
    data class Offer(
        override val callId: String,
        val conversationId: String,
        val video: Boolean,
        val sdp: String,
        val fromUserId: String = "",
        val peerId: String = "",
    ) : CallSignal

    data class Answer(
        override val callId: String,
        val conversationId: String,
        val video: Boolean,
        val sdp: String,
        val fromUserId: String = "",
        val peerId: String = "",
    ) : CallSignal

    data class Ice(override val callId: String, val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String, val peerId: String = "") : CallSignal

    /**
     * The call is over for us. Reasons: "hangup", "declined", "cancelled", "busy", "failed"; in group calls also
     * "full" (no room to join) and "ended" (nothing left to rejoin).
     */
    data class End(override val callId: String, val reason: String) : CallSignal

    // Group calls, received

    data class Ring(override val callId: String, val conversationId: String, val video: Boolean, val fromUserId: String) : CallSignal

    /** Answer to [Join]. [callId] differs from [requestId] (the id we joined with) when a call was already running. */
    data class Participants(
        override val callId: String,
        val requestId: String,
        val conversationId: String,
        val video: Boolean,
        /** Everyone else in the call. */
        val userIds: List<String>,
    ) : CallSignal

    /** Our own id means that another phone of ours joined: this one stops ringing, or hands the call over. */
    data class Joined(override val callId: String, val userId: String) : CallSignal
    data class Left(override val callId: String, val userId: String) : CallSignal

    // Group calls, sent

    /** Starts the conversation's call, or joins the one that is already running. */
    data class Join(override val callId: String, val conversationId: String, val video: Boolean) : CallSignal
    data class Leave(override val callId: String) : CallSignal
    data class Decline(override val callId: String) : CallSignal
}

/** A STUN or TURN server for a call. TURN entries carry short-lived credentials from the back end. */
data class IceServer(val urls: List<String>, val username: String? = null, val credential: String? = null)
