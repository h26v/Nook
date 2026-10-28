package vn.ltdd.nook.data

/** WebRTC signaling messages, relayed by the back end over the WebSocket (`call.*` events). */
sealed interface CallSignal {
    val callId: String

    /** [fromUserId] is filled in by the server on incoming signals. */
    data class Offer(override val callId: String, val conversationId: String, val video: Boolean, val sdp: String, val fromUserId: String = "") : CallSignal
    data class Answer(override val callId: String, val conversationId: String, val video: Boolean, val sdp: String, val fromUserId: String = "") : CallSignal
    data class Ice(override val callId: String, val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String) : CallSignal

    /** Reasons: "hangup", "declined", "cancelled", "busy", "failed". */
    data class End(override val callId: String, val reason: String) : CallSignal
}
