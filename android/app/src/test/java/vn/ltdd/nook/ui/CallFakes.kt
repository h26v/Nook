package vn.ltdd.nook.ui

import android.content.Context
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import vn.ltdd.nook.call.CallEngine
import vn.ltdd.nook.call.CallEngineListener
import vn.ltdd.nook.call.VideoSurfaces
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.data.IceServer

/** A [FakeChatRepository] that pretends to support real calls and records the signals it is asked to send. */
internal class SignalingRepo(scope: CoroutineScope, private val delegate: FakeChatRepository = FakeChatRepository(scope, simulateReplies = false)) :
    ChatRepository by delegate {
    val sent = mutableListOf<CallSignal>()
    val incoming = MutableSharedFlow<CallSignal>(extraBufferCapacity = 16)
    override val callSignals: SharedFlow<CallSignal> get() = incoming
    override val supportsRealCalls: Boolean = true
    override fun sendCallSignal(signal: CallSignal) {
        sent += signal
    }
    override suspend fun iceServers(): List<IceServer> = listOf(TURN)

    companion object {
        val TURN = IceServer(listOf("turn:203.0.113.5:3478"), "123:u", "pw")
    }
}

/** Records what it is asked to do and sends the signals a real engine would. */
internal class FakeEngine(val listener: CallEngineListener) : CallEngine {
    val calls = mutableListOf<String>()
    var iceServers: List<IceServer>? = null
    var camera: Boolean? = null
    private var callId = ""
    private var conversationId = ""
    private var withVideo = false

    override fun open(callId: String, conversationId: String, video: Boolean, camera: Boolean, iceServers: List<IceServer>, group: Boolean) {
        calls += if (group) "openGroup" else "open"
        this.callId = callId
        this.conversationId = conversationId
        this.iceServers = iceServers
        this.camera = camera
        withVideo = video
    }
    override fun connect(peerId: String) {
        calls += "offer:$peerId"
        listener.onLocalSignal(CallSignal.Offer(callId, conversationId, withVideo, "offer-sdp", peerId = peerId))
    }
    override fun onRemoteSignal(signal: CallSignal) {
        when (signal) {
            is CallSignal.Offer -> {
                calls += "answer:${signal.peerId}"
                listener.onLocalSignal(CallSignal.Answer(callId, conversationId, withVideo, "answer-sdp", peerId = signal.peerId))
            }
            is CallSignal.Answer -> calls += "answered:${signal.peerId}"
            is CallSignal.Ice -> calls += "ice:${signal.peerId}"
            else -> calls += "unexpected:$signal"
        }
    }
    override fun disconnect(peerId: String) { calls += "disconnect:$peerId" }
    override fun setMuted(muted: Boolean) { calls += "muted:$muted" }
    override fun setSpeaker(on: Boolean) = Unit
    override fun setCameraEnabled(enabled: Boolean) { camera = enabled }
    override val video: VideoSurfaces = object : VideoSurfaces {
        override fun createView(context: Context, peerId: String?): View = throw UnsupportedOperationException()
        override fun releaseView(view: View) = Unit
    }
    override val hasLocalVideo: Boolean get() = camera == true
    override fun switchCamera() { calls += "switch" }
    override val canSwitchCamera: Boolean get() = camera != null
    override fun release() { calls += "release" }
}
