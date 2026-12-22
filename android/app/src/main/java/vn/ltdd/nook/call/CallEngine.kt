package vn.ltdd.nook.call

import android.content.Context
import android.view.View
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.IceServer

/**
 * Callbacks from a [CallEngine]. Always delivered on the main thread. `peerId` is the other participant in a group
 * call, and [CallEngine.ONLY_PEER] in a 1-1 call.
 */
interface CallEngineListener {
    /** A signal (offer, answer, ICE candidate) to send to the other side. */
    fun onLocalSignal(signal: CallSignal)
    fun onConnected(peerId: String)

    /** The media connection failed or was lost. */
    fun onFailed(peerId: String)

    /** Whether video from [peerId] is arriving. False again when they turn their camera off. */
    fun onRemoteVideo(peerId: String, available: Boolean)
}

/**
 * One call's media: our microphone and camera, and a connection to each other person. A 1-1 call has one
 * connection, a group call one per participant. [WebRtcCallEngine] is the real one; the call ViewModels fall back
 * to a simulation when no engine is available (fake back end, unit tests).
 */
interface CallEngine {
    /**
     * Opens the microphone, and the camera when [camera] is set. Call this first.
     * @param video whether this is a video call. It can be received without a camera.
     * @param iceServers empty means a default STUN server.
     * @param group sends smaller video, because every participant gets a separate copy.
     */
    fun open(callId: String, conversationId: String, video: Boolean, camera: Boolean, iceServers: List<IceServer> = emptyList(), group: Boolean = false)

    /** Starts connecting to [peerId] by sending an offer. An existing connection to them is replaced. */
    fun connect(peerId: String = ONLY_PEER)

    /** Applies a signal from the other side. An offer is answered, replacing any connection to that person. */
    fun onRemoteSignal(signal: CallSignal)

    /** Closes the connection to someone who left. */
    fun disconnect(peerId: String)

    fun setMuted(muted: Boolean)
    fun setSpeaker(on: Boolean)

    /** Turns our picture on or off; opens the camera if the call started without it. */
    fun setCameraEnabled(enabled: Boolean)

    /** Changes between the front and the back camera. The call keeps going; only the picture changes. */
    fun switchCamera()

    /** True when this device has both cameras and one of them is open. */
    val canSwitchCamera: Boolean

    /** Renders video into views; null for engines without video. */
    val video: VideoSurfaces?

    /** False when no camera is open (some emulators have none): the self view then shows the avatar. */
    val hasLocalVideo: Boolean

    fun release()

    companion object {
        /** The other person in a 1-1 call. */
        const val ONLY_PEER = ""
    }
}

/** Lets the UI attach Android views to the call's video tracks without knowing about WebRTC. */
interface VideoSurfaces {
    /** @param peerId whose video to show; null shows our own camera. */
    fun createView(context: Context, peerId: String?): View
    fun releaseView(view: View)
}
