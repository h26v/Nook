package vn.ltdd.nook.call

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.IceServer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Process-wide WebRTC objects: initialized once, shared by every call. */
object WebRtc {
    @Volatile private var factory: PeerConnectionFactory? = null
    val egl: EglBase by lazy { EglBase.create() }

    /**
     * Runs what waits for the phone's audio and camera services (closing connections, freeing media, the audio mode,
     * mute and camera off), one at a time and in order. On the main thread a slow or stuck service would freeze the app.
     */
    val background: Executor = Executors.newSingleThreadExecutor { task -> Thread(task, "nook-call").apply { isDaemon = true } }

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
 * Voice or video over WebRTC: our own media plus one [PeerConnection] per other person (a mesh in group calls).
 * Signaling (offer, answer, ICE) goes through [CallEngineListener.onLocalSignal] and the back end's WebSocket.
 * NAT traversal uses the STUN/TURN servers from the back end (`GET /calls/ice-servers`); without them it falls back
 * to Google's public STUN server, which only works when the phones can reach each other directly.
 *
 * All state is confined to the main thread; WebRTC's own callbacks are posted to it. What waits for the
 * audio and camera services runs on [WebRtc.background]; nothing on the main thread uses an object once it is closed.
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
    private var group = false
    private var rtcConfig = PeerConnection.RTCConfiguration(emptyList())
    private val peers = mutableMapOf<String, Peer>()

    /** Candidates that arrived before the offer they belong to. */
    private val earlyIce = mutableMapOf<String, MutableList<IceCandidate>>()

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var localVideo: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private val cameras = Camera2Enumerator(app)

    /** The self view is mirrored for the front camera only. */
    private var frontCamera = true
    private var switchingCamera = false

    /**
     * Views on screen and whose video each one shows ([OURS] or a peer id). Frames are handed out from here on WebRTC's
     * threads: adding a view to the track itself would make the main thread wait for the audio thread.
     */
    private val renderers = ConcurrentHashMap<SurfaceViewRenderer, String>()
    private var released = false

    override fun open(callId: String, conversationId: String, video: Boolean, camera: Boolean, iceServers: List<IceServer>, group: Boolean) {
        this.callId = callId
        this.conversationId = conversationId
        this.withVideo = video
        this.group = group
        WebRtc.background.execute { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
        setSpeaker(video)

        val servers = iceServers.ifEmpty { listOf(IceServer(listOf(STUN))) }
        Log.i(TAG, "call $callId: ICE servers ${servers.flatMap { it.urls }}")
        rtcConfig = PeerConnection.RTCConfiguration(servers.map(::toRtc)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("audio0", audioSource)
        if (video && camera) startCamera()
        if (video) main.postDelayed(watchVideo, VIDEO_CHECK_MS)
    }

    override fun connect(peerId: String) {
        newPeer(peerId).offer()
    }

    override fun onRemoteSignal(signal: CallSignal) {
        when (signal) {
            is CallSignal.Offer -> newPeer(signal.peerId).answer(signal.sdp)
            is CallSignal.Answer -> peers[signal.peerId]?.onAnswer(signal.sdp)
            is CallSignal.Ice -> {
                Log.d(TAG, "remote candidate ${candidateType(signal.candidate)}")
                val candidate = IceCandidate(signal.sdpMid, signal.sdpMLineIndex, signal.candidate)
                peers[signal.peerId]?.addIce(candidate) ?: earlyIce.getOrPut(signal.peerId) { mutableListOf() }.add(candidate)
            }
            else -> Unit
        }
    }

    override fun disconnect(peerId: String) {
        peers.remove(peerId)?.close()
        earlyIce.remove(peerId)
    }

    private fun newPeer(peerId: String): Peer {
        peers.remove(peerId)?.close()
        return Peer(peerId).also { peers[peerId] = it }
    }

    // ---------------------------------------------------------------- our own media

    /** Opens the front camera if there is one. Emulators without a camera simply send no video. */
    private fun startCamera() {
        runCatching {
            val name = camera(front = true) ?: cameras.deviceNames.firstOrNull() ?: return
            val cap = cameras.createCapturer(name, null) ?: return
            frontCamera = cameras.isFrontFacing(name)
            val helper = SurfaceTextureHelper.create("nook-camera", WebRtc.egl.eglBaseContext)
            val source = factory.createVideoSource(false)
            cap.initialize(helper, app, source.capturerObserver)
            capturer = cap
            textureHelper = helper
            videoSource = source
            capture(cap)
            val track = factory.createVideoTrack("video0", source)
            localVideo = track
            track.addSink { show(OURS, it) }
        }.onFailure { Log.w(TAG, "camera: ${it.message}") }
    }

    /** A group call sends one copy per participant, so each copy is smaller. */
    private fun capture(cap: CameraVideoCapturer) = if (group) cap.startCapture(480, 360, 20) else cap.startCapture(640, 480, 30)

    /** The main camera on that side; phones list extra lenses (wide, macro) after it. */
    private fun camera(front: Boolean): String? = cameras.deviceNames.firstOrNull { if (front) cameras.isFrontFacing(it) else cameras.isBackFacing(it) }

    override val hasLocalVideo: Boolean get() = localVideo != null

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
                renderers.filterValues { it == OURS }.keys.forEach { it.setMirror(isFrontCamera) }
            }

            override fun onCameraSwitchError(error: String?) = post {
                Log.w(TAG, "switching the camera failed: $error")
                switchingCamera = false
            }
        }, target)
    }

    override fun setMuted(muted: Boolean) {
        val track = audioTrack ?: return
        WebRtc.background.execute { track.setEnabled(!muted) }
    }

    @Suppress("DEPRECATION")
    override fun setSpeaker(on: Boolean) {
        WebRtc.background.execute { audioManager.isSpeakerphoneOn = on }
    }

    override fun setCameraEnabled(enabled: Boolean) {
        val cap = capturer
        if (cap != null) {
            val track = localVideo
            WebRtc.background.execute {
                track?.setEnabled(enabled)
                runCatching { if (enabled) capture(cap) else cap.stopCapture() }
            }
        } else if (enabled && withVideo && !released) {
            startCamera()
            peers.values.forEach { it.sendOurVideo() }
        }
    }

    // ---------------------------------------------------------------- video on screen

    override val video: VideoSurfaces = object : VideoSurfaces {
        override fun createView(context: Context, peerId: String?): View {
            val local = peerId == null
            val view = SurfaceViewRenderer(context)
            view.init(WebRtc.egl.eglBaseContext, null)
            view.setMirror(local && frontCamera)
            view.setEnableHardwareScaler(true)
            // Our own picture floats above the other person's in a 1-1 call.
            if (local) view.setZOrderMediaOverlay(true)
            renderers[view] = peerId ?: OURS
            return view
        }

        override fun releaseView(view: View) {
            val renderer = view as? SurfaceViewRenderer ?: return
            if (renderers.remove(renderer) != null) renderer.release()
        }
    }

    /** Called on a WebRTC thread for every frame. A view that was just released drops it. */
    private fun show(whose: String, frame: VideoFrame) = renderers.forEach { (view, shown) -> if (shown == whose) view.onFrame(frame) }

    /** Someone who turns their camera off just stops sending; the last picture must not stay frozen on screen. */
    private val watchVideo = object : Runnable {
        override fun run() {
            if (released) return
            peers.values.toList().forEach { it.checkVideo() }
            main.postDelayed(this, VIDEO_CHECK_MS)
        }
    }

    override fun release() {
        if (released) return
        released = true
        main.removeCallbacks(watchVideo)
        renderers.keys.forEach { it.release() }
        renderers.clear()
        val camera = capturer
        val helper = textureHelper
        val media = listOf(localVideo, audioTrack)
        val sources = listOf(videoSource, audioSource)
        WebRtc.background.execute {
            runCatching { camera?.stopCapture() }
            camera?.dispose()
            helper?.dispose()
        }
        peers.values.forEach { it.close() }
        peers.clear()
        WebRtc.background.execute {
            media.forEach { it?.dispose() }
            sources.forEach { it?.dispose() }
        }
        capturer = null
        textureHelper = null
        localVideo = null
        videoSource = null
        audioTrack = null
        audioSource = null
        WebRtc.background.execute { audioManager.mode = AudioManager.MODE_NORMAL }
        setSpeaker(false)
    }

    private fun toRtc(server: IceServer): PeerConnection.IceServer =
        PeerConnection.IceServer.builder(server.urls).apply {
            server.username?.let(::setUsername)
            server.credential?.let(::setPassword)
        }.createIceServer()

    private fun post(block: () -> Unit) {
        main.post { if (!released) block() }
    }

    // ---------------------------------------------------------------- one other person

    private inner class Peer(val id: String) : PeerConnection.Observer, VideoSink {
        private val pendingIce = mutableListOf<IceCandidate>()
        private var remoteDescriptionSet = false
        private var closed = false
        private var showingVideo = false

        @Volatile private var lastFrameAt = 0L

        private val connection: PeerConnection? = factory.createPeerConnection(rtcConfig, this)

        fun offer() {
            val pc = connection ?: return fail()
            val both = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, listOf(STREAM))
            pc.addTransceiver(audioTrack, both)
            // Always both ways, even without a camera, so one can be turned on later without negotiating again.
            if (withVideo) pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, both)
            sendOurVideo()
            pc.createOffer(sdp { offer ->
                pc.setLocalDescription(sdp {
                    listener.onLocalSignal(CallSignal.Offer(callId, conversationId, withVideo, offer.description, peerId = id))
                }, offer)
            }, MediaConstraints())
        }

        fun answer(offerSdp: String) {
            val pc = connection ?: return fail()
            pendingIce += earlyIce.remove(id).orEmpty()
            pc.setRemoteDescription(sdp {
                pc.transceivers.forEach { transceiver ->
                    if (transceiver.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) transceiver.sender.setTrack(audioTrack, false)
                    transceiver.sender.streams = listOf(STREAM)
                    transceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                }
                sendOurVideo()
                onRemoteDescriptionSet()
                pc.createAnswer(sdp { answer ->
                    pc.setLocalDescription(sdp {
                        listener.onLocalSignal(CallSignal.Answer(callId, conversationId, withVideo, answer.description, peerId = id))
                    }, answer)
                }, MediaConstraints())
            }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
        }

        fun onAnswer(answerSdp: String) {
            val pc = connection ?: return
            if (pc.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return
            pc.setRemoteDescription(sdp { onRemoteDescriptionSet() }, SessionDescription(SessionDescription.Type.ANSWER, answerSdp))
        }

        /** Candidates can arrive before the remote description; they are applied once it is set. */
        fun addIce(candidate: IceCandidate) {
            if (remoteDescriptionSet) connection?.addIceCandidate(candidate) else pendingIce += candidate
        }

        private fun onRemoteDescriptionSet() {
            remoteDescriptionSet = true
            pendingIce.forEach { connection?.addIceCandidate(it) }
            pendingIce.clear()
        }

        private fun videoSender() = connection?.transceivers?.firstOrNull { it.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO }?.sender

        fun sendOurVideo() {
            videoSender()?.setTrack(localVideo, false)
        }

        private fun limitBitrate() {
            val sender = videoSender() ?: return
            sender.parameters = sender.parameters.apply { encodings.forEach { it.maxBitrateBps = GROUP_VIDEO_BPS } }
        }

        fun checkVideo() {
            val arriving = lastFrameAt > 0 && SystemClock.elapsedRealtime() - lastFrameAt < VIDEO_LOST_MS
            if (arriving == showingVideo) return
            showingVideo = arriving
            listener.onRemoteVideo(id, arriving)
        }

        /** Called on a WebRTC thread for every frame. */
        override fun onFrame(frame: VideoFrame) {
            val first = lastFrameAt == 0L
            lastFrameAt = SystemClock.elapsedRealtime()
            if (first) onMain { checkVideo() }
            show(id, frame)
        }

        fun close() {
            closed = true
            // Also disposes the other person's track.
            WebRtc.background.execute { connection?.dispose() }
        }

        private fun onMain(block: () -> Unit) = post { if (!closed) block() }

        private fun fail() = onMain { listener.onFailed(id) }

        override fun onIceCandidate(candidate: IceCandidate) = onMain {
            Log.d(TAG, "local candidate ${candidateType(candidate.sdp)}")
            listener.onLocalSignal(CallSignal.Ice(callId, candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp, peerId = id))
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = onMain {
            Log.i(TAG, "call $callId $id: connection $newState")
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    if (group) limitBitrate()
                    listener.onConnected(id)
                }
                PeerConnection.PeerConnectionState.FAILED -> listener.onFailed(id)
                else -> Unit
            }
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? VideoTrack ?: return
            onMain { track.addSink(this) }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            Log.i(TAG, "call $callId $id: ICE $state")
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            Log.d(TAG, "call $callId $id: gathering $state")
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit

        /** SdpObserver that runs [onSuccess] on the main thread; any failure fails this connection. */
        private fun sdp(onSuccess: (SessionDescription) -> Unit) = object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = onMain { onSuccess(description) }
            override fun onSetSuccess() = onMain { onSuccess(SessionDescription(SessionDescription.Type.ANSWER, "")) }
            override fun onCreateFailure(error: String?) = failed(error)
            override fun onSetFailure(error: String?) = failed(error)
            private fun failed(error: String?) {
                Log.w(TAG, "call $callId $id: $error")
                fail()
            }
        }
    }

    private companion object {
        const val TAG = "NookCall"
        const val STUN = "stun:stun.l.google.com:19302"
        const val STREAM = "nook"

        /** Our own picture. Never a peer id: those are user ids, or [CallEngine.ONLY_PEER], which is empty. */
        const val OURS = "ours"
        const val GROUP_VIDEO_BPS = 350_000
        const val VIDEO_CHECK_MS = 1_000L
        const val VIDEO_LOST_MS = 3_000L

        /** "host", "srflx" (seen through STUN) or "relay" (TURN), read from the candidate line; addresses are not logged. */
        fun candidateType(sdp: String): String = sdp.substringAfter(" typ ", "?").substringBefore(' ')
    }
}
