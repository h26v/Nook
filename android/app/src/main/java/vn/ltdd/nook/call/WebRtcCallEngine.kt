package vn.ltdd.nook.call

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.IceServer

/** Process-wide WebRTC objects: initialized once, shared by every call. */
object WebRtc {
    @Volatile private var factory: PeerConnectionFactory? = null
    val egl: EglBase by lazy { EglBase.create() }

    fun factory(context: Context): PeerConnectionFactory = factory ?: synchronized(this) {
        factory ?: run {
            val app = context.applicationContext
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
            PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .setAudioDeviceModule(JavaAudioDeviceModule.builder(app).createAudioDeviceModule())
                .createPeerConnectionFactory()
                .also { factory = it }
        }
    }
}

/**
 * 1-1 voice or video call over WebRTC. Signaling (offer, answer, ICE) goes through [CallEngineListener.onLocalSignal]
 * and the back end's WebSocket. NAT traversal uses the STUN/TURN servers from the back end
 * (`GET /calls/ice-servers`); without them it falls back to Google's public STUN server, which only works
 * when the phones can reach each other directly.
 *
 * ICE progress is logged under the `NookCall` tag (`adb logcat -s NookCall`).
 */
class WebRtcCallEngine(context: Context, private val listener: CallEngineListener) : CallEngine {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val factory = WebRtc.factory(app)
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var callId = ""
    private var conversationId = ""
    private var withVideo = false
    private var peer: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var localVideo: VideoTrack? = null
    private var remoteVideo: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private val cameras = Camera2Enumerator(app)
    /** The self view is mirrored for the front camera only. */
    private var frontCamera = true
    private var switchingCamera = false
    private var remoteDescriptionSet = false
    private val pendingIce = mutableListOf<IceCandidate>()
    private val renderers = mutableMapOf<SurfaceViewRenderer, Boolean>()
    private var released = false

    override fun startOutgoing(callId: String, conversationId: String, video: Boolean, iceServers: List<IceServer>) {
        setUp(callId, conversationId, video, iceServers)
        val pc = peer ?: return fail()
        pc.createOffer(sdp { offer ->
            pc.setLocalDescription(sdp {
                post { listener.onLocalSignal(CallSignal.Offer(callId, conversationId, video, offer.description)) }
            }, offer)
        }, constraints())
    }

    override fun accept(callId: String, conversationId: String, video: Boolean, offerSdp: String, iceServers: List<IceServer>) {
        setUp(callId, conversationId, video, iceServers)
        val pc = peer ?: return fail()
        pc.setRemoteDescription(sdp {
            post { remoteDescriptionSet = true; drainIce() }
            pc.createAnswer(sdp { answer ->
                pc.setLocalDescription(sdp {
                    post { listener.onLocalSignal(CallSignal.Answer(callId, conversationId, video, answer.description)) }
                }, answer)
            }, constraints())
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
    }

    override fun onRemoteSignal(signal: CallSignal) {
        val pc = peer
        if (pc == null) {
            // The other side trickles candidates while this phone is still ringing: keep them for accept().
            if (signal is CallSignal.Ice && !released) pendingIce += IceCandidate(signal.sdpMid, signal.sdpMLineIndex, signal.candidate)
            return
        }
        when (signal) {
            is CallSignal.Answer -> if (!remoteDescriptionSet) {
                pc.setRemoteDescription(sdp { post { remoteDescriptionSet = true; drainIce() } }, SessionDescription(SessionDescription.Type.ANSWER, signal.sdp))
            }
            is CallSignal.Ice -> {
                val candidate = IceCandidate(signal.sdpMid, signal.sdpMLineIndex, signal.candidate)
                Log.d(TAG, "remote candidate ${candidateType(signal.candidate)}")
                // Candidates can arrive before the remote description; they are applied once it is set.
                if (remoteDescriptionSet) pc.addIceCandidate(candidate) else pendingIce += candidate
            }
            else -> Unit
        }
    }

    private fun drainIce() {
        val pc = peer ?: return
        pendingIce.forEach { pc.addIceCandidate(it) }
        pendingIce.clear()
    }

    private fun setUp(callId: String, conversationId: String, video: Boolean, iceServers: List<IceServer>) {
        this.callId = callId
        this.conversationId = conversationId
        this.withVideo = video
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = video

        val servers = iceServers.ifEmpty { listOf(IceServer(listOf(STUN))) }
        Log.i(TAG, "call $callId: ICE servers ${servers.flatMap { it.urls }}")
        val config = PeerConnection.RTCConfiguration(servers.map(::toRtc)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = factory.createPeerConnection(config, observer) ?: return
        peer = pc

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("audio0", audioSource).also { pc.addTrack(it, listOf("nook")) }

        if (video) startCamera()?.let { track -> pc.addTrack(track, listOf("nook")) }
        // Receive video even if this device has no camera.
        if (video && localVideo == null) {
            pc.addTransceiver(org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        }
    }

    /** Opens the front camera if there is one. Emulators without a camera simply send no video. */
    private fun startCamera(): VideoTrack? = runCatching {
        val name = camera(front = true) ?: cameras.deviceNames.firstOrNull() ?: return null
        val cap = cameras.createCapturer(name, null) ?: return null
        frontCamera = cameras.isFrontFacing(name)
        val helper = SurfaceTextureHelper.create("nook-camera", WebRtc.egl.eglBaseContext)
        val source = factory.createVideoSource(false)
        cap.initialize(helper, app, source.capturerObserver)
        cap.startCapture(640, 480, 30)
        capturer = cap
        textureHelper = helper
        videoSource = source
        factory.createVideoTrack("video0", source).also { track ->
            localVideo = track
            renderers.filterValues { it }.keys.forEach { track.addSink(it) }
        }
    }.getOrNull()

    /** The main camera on that side; phones list extra lenses (wide, macro) after it. */
    private fun camera(front: Boolean): String? = cameras.deviceNames.firstOrNull { if (front) cameras.isFrontFacing(it) else cameras.isBackFacing(it) }

    override val canSwitchCamera: Boolean
        get() = capturer != null && runCatching { camera(front = true) != null && camera(front = false) != null }.getOrDefault(false)

    override fun switchCamera() {
        val cap = capturer ?: return
        val target = camera(front = !frontCamera) ?: return
        if (switchingCamera) return
        switchingCamera = true
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) = post {
                switchingCamera = false
                frontCamera = isFrontCamera
                renderers.filterValues { it }.keys.forEach { it.setMirror(isFrontCamera) }
            }

            override fun onCameraSwitchError(error: String?) = post {
                Log.w(TAG, "switching the camera failed: $error")
                switchingCamera = false
            }
        }, target)
    }

    override fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    @Suppress("DEPRECATION")
    override fun setSpeaker(on: Boolean) {
        audioManager.isSpeakerphoneOn = on
    }

    override fun setCameraEnabled(enabled: Boolean) {
        localVideo?.setEnabled(enabled)
        val cap = capturer ?: return
        runCatching { if (enabled) cap.startCapture(640, 480, 30) else cap.stopCapture() }
    }

    override val hasLocalVideo: Boolean get() = localVideo != null

    override val video: VideoSurfaces = object : VideoSurfaces {
        override fun createView(context: Context, local: Boolean): View {
            val view = SurfaceViewRenderer(context)
            view.init(WebRtc.egl.eglBaseContext, null)
            view.setMirror(local && frontCamera)
            view.setEnableHardwareScaler(true)
            if (local) view.setZOrderMediaOverlay(true)
            renderers[view] = local
            (if (local) localVideo else remoteVideo)?.addSink(view)
            return view
        }

        override fun releaseView(view: View) {
            val renderer = view as? SurfaceViewRenderer ?: return
            val local = renderers.remove(renderer) ?: return
            runCatching { (if (local) localVideo else remoteVideo)?.removeSink(renderer) }
            renderer.release()
        }
    }

    override fun release() {
        if (released) return
        released = true
        renderers.keys.toList().forEach { video.releaseView(it) }
        runCatching { capturer?.stopCapture() }
        capturer?.dispose()
        textureHelper?.dispose()
        peer?.dispose()
        localVideo?.dispose()
        videoSource?.dispose()
        audioTrack?.dispose()
        audioSource?.dispose()
        peer = null
        audioManager.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = false
    }

    private fun toRtc(server: IceServer): PeerConnection.IceServer =
        PeerConnection.IceServer.builder(server.urls).apply {
            server.username?.let(::setUsername)
            server.credential?.let(::setPassword)
        }.createIceServer()

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = post {
            Log.d(TAG, "local candidate ${candidateType(candidate.sdp)}")
            listener.onLocalSignal(CallSignal.Ice(callId, candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp))
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = post {
            Log.i(TAG, "call $callId: connection $newState")
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> listener.onConnected()
                PeerConnection.PeerConnectionState.FAILED -> listener.onFailed()
                else -> Unit
            }
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? VideoTrack ?: return
            post {
                remoteVideo = track
                renderers.filterValues { !it }.keys.forEach { track.addSink(it) }
                listener.onRemoteVideo(true)
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            Log.i(TAG, "call $callId: ICE $state")
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            Log.d(TAG, "call $callId: gathering $state")
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
    }

    private fun constraints() = MediaConstraints().apply {
        mandatory += MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true")
        mandatory += MediaConstraints.KeyValuePair("OfferToReceiveVideo", withVideo.toString())
    }

    private fun post(block: () -> Unit) {
        main.post { if (!released) block() }
    }

    private fun fail() = post { listener.onFailed() }

    /** SdpObserver that only cares about success; failures end the call. */
    private fun sdp(onSuccess: (SessionDescription) -> Unit = {}) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = onSuccess(description)
        override fun onSetSuccess() = onSuccess(SessionDescription(SessionDescription.Type.ANSWER, ""))
        override fun onCreateFailure(error: String?) = fail()
        override fun onSetFailure(error: String?) = fail()
    }

    private companion object {
        const val TAG = "NookCall"
        const val STUN = "stun:stun.l.google.com:19302"

        /** "host", "srflx" (seen through STUN) or "relay" (TURN), read from the candidate line; addresses are not logged. */
        fun candidateType(sdp: String): String = sdp.substringAfter(" typ ", "?").substringBefore(' ')
    }
}
