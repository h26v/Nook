package vn.ltdd.nook.call

import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.IceServer

/** Callbacks from a [CallEngine]. Always delivered on the main thread. */
interface CallEngineListener {
    /** A signal (offer, answer, ICE candidate) to send to the other side. */
    fun onLocalSignal(signal: CallSignal)
    fun onConnected()

    /** The media connection failed or was lost. */
    fun onFailed()
    fun onRemoteVideo(available: Boolean)
}

/**
 * One call's media connection. [WebRtcCallEngine] is the real one; the call ViewModel falls back to a
 * simulation when no engine is available (fake back end, unit tests).
 */
interface CallEngine {
    /** Opens microphone (and camera for [video]) and creates the offer. Empty [iceServers] means a default STUN server. */
    fun startOutgoing(callId: String, conversationId: String, video: Boolean, iceServers: List<IceServer> = emptyList())

    /** Answers an incoming [offerSdp]. */
    fun accept(callId: String, conversationId: String, video: Boolean, offerSdp: String, iceServers: List<IceServer> = emptyList())

    /** Applies a signal from the other side (answer or ICE candidate). */
    fun onRemoteSignal(signal: CallSignal)

    fun setMuted(muted: Boolean)
    fun setSpeaker(on: Boolean)
    fun setCameraEnabled(enabled: Boolean)

    /** Changes between the front and the back camera. The call keeps going; only the picture changes. */
    fun switchCamera()

    /** True when this device has both cameras and one of them is open. */
    val canSwitchCamera: Boolean

    /** Renders video into views; null for engines without video (or no camera). */
    val video: VideoSurfaces?

    /** False when this device has no camera (some emulators): the self view then shows the avatar. */
    val hasLocalVideo: Boolean

    fun release()
}

/** Lets the UI attach Android views to the call's video tracks without knowing about WebRTC. */
interface VideoSurfaces {
    fun createView(context: android.content.Context, local: Boolean): android.view.View
    fun releaseView(view: android.view.View)
}
