package vn.ltdd.nook.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.call.CallEngine
import vn.ltdd.nook.call.CallEngineListener
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository
import java.util.UUID

enum class CallPhase {
    /** Someone is calling us; waiting for accept or decline. */
    Incoming,
    /** We are calling; the other phones are ringing. */
    Calling,
    /** Answered, media is connecting. */
    Connecting,
    Connected,
    Ended,
}

/** Another person in a group call. */
data class CallParticipant(
    val userId: String,
    val connected: Boolean = false,
    /** Their video is arriving; false while their camera is off. */
    val video: Boolean = false,
)

data class CallUiState(
    val phase: CallPhase = CallPhase.Calling,
    /** A video call; the camera itself may still be off. */
    val video: Boolean = false,
    val seconds: Int = 0,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val cameraOn: Boolean = true,
    /** 1-1 call: the other person's video is arriving. */
    val remoteVideo: Boolean = false,
    /** Group call: everyone else in it, in the order they joined. */
    val participants: List<CallParticipant> = emptyList(),
    /** Our camera is open; without one the self view shows the avatar. */
    val localVideo: Boolean = false,
    val canSwitchCamera: Boolean = false,
    /** The screen should ask for microphone (and camera) permission, then call [BaseCallViewModel.onPermissions]. */
    val needsPermissions: Boolean = false,
    /** Set when the group call had no room for us. */
    val full: Boolean = false,
) {
    val connected: Boolean get() = phase == CallPhase.Connected
}

/**
 * What 1-1 and group calls share: phases, permissions, the timer and the controls. With a [CallManager] whose back
 * end supports calls, subclasses run a real WebRTC call with signaling over the WebSocket; otherwise (fake back end,
 * unit tests) they simulate one. Everything lives in the ViewModel, so rotating the phone keeps the call.
 */
abstract class BaseCallViewModel(
    protected val repository: ChatRepository,
    val conversationId: String,
    video: Boolean,
    protected val calls: CallManager?,
    protected val incomingCallId: String?,
) : ViewModel(), CallEngineListener {

    protected val incoming = incomingCallId?.let { calls?.pending(it) }

    /** Who is calling, when the screen was opened for an incoming call. */
    val callerId: String? get() = incoming?.fromUserId
    protected var callId: String = incomingCallId ?: UUID.randomUUID().toString()
    protected val engine: CallEngine? = calls?.createEngine(this)
    val videoSurfaces get() = engine?.video

    protected val ui = MutableStateFlow(
        CallUiState(
            phase = if (incoming != null) CallPhase.Incoming else CallPhase.Calling,
            video = video,
            cameraOn = video,
            speaker = video,
            needsPermissions = engine != null && incomingCallId == null,
        ),
    )
    val state: StateFlow<CallUiState> = ui.asStateFlow()
    protected val phase: CallPhase get() = ui.value.phase

    private var ticker: Job? = null
    private var timeout: Job? = null
    private var closeHandled = false

    /** Permissions are granted: start calling, or answer. */
    protected abstract fun onReady()

    /** Tells the others that we are out, however far the call got. */
    protected abstract fun sayGoodbye()

    /** Called by subclasses once they are constructed. */
    protected fun begin() {
        when {
            engine == null -> simulate()
            incomingCallId != null && incoming == null -> finish(notify = false) // The caller already hung up.
            else -> listenForSignals()
        }
    }

    protected abstract fun simulate()
    protected abstract fun listenForSignals()

    /** Result of the permission request made by the screen. A video call works without a camera, not without a microphone. */
    fun onPermissions(granted: Boolean, camera: Boolean = granted) {
        ui.update { it.copy(needsPermissions = false, cameraOn = it.cameraOn && camera) }
        if (engine == null || phase == CallPhase.Ended) return
        if (granted) onReady() else finish()
    }

    /** Incoming call: the user tapped accept. Permissions are asked first. */
    fun accept() {
        if (phase != CallPhase.Incoming) return
        ui.update { it.copy(needsPermissions = true) }
    }

    fun decline() = finish()

    /** The user hung up (or left the screen). */
    fun end() = finish()

    protected suspend fun openEngine(engine: CallEngine, group: Boolean) {
        // TURN credentials are short-lived, so they are fetched for each call.
        val iceServers = repository.iceServers()
        if (phase == CallPhase.Ended) return
        val s = ui.value
        engine.open(callId, conversationId, s.video, camera = s.video && s.cameraOn, iceServers = iceServers, group = group)
        // Buttons pressed while we were waiting for the servers.
        engine.setMuted(ui.value.muted)
        engine.setSpeaker(ui.value.speaker)
        updateCamera(engine)
    }

    private fun updateCamera(engine: CallEngine) = ui.update { it.copy(localVideo = engine.hasLocalVideo, canSwitchCamera = engine.canSwitchCamera) }

    /** Gives up if nobody is connected in time. */
    protected fun startTimeout(ms: Long) {
        timeout?.cancel()
        timeout = viewModelScope.launch {
            delay(ms)
            if (phase != CallPhase.Connected) finish()
        }
    }

    protected fun markConnected() {
        if (phase == CallPhase.Connected || phase == CallPhase.Ended) return
        timeout?.cancel()
        ui.update { it.copy(phase = CallPhase.Connected) }
        ticker = viewModelScope.launch {
            while (true) {
                delay(1000)
                ui.update { it.copy(seconds = it.seconds + 1) }
            }
        }
    }

    /** @param notify false when the other side ended the call, so there is nobody to tell. */
    protected fun finish(notify: Boolean = true, full: Boolean = false) {
        if (phase == CallPhase.Ended) return
        ticker?.cancel()
        timeout?.cancel()
        if (engine != null && notify) sayGoodbye()
        ui.update { it.copy(phase = CallPhase.Ended, full = full, needsPermissions = false) }
        engine?.release()
        calls?.detach(callId)
        repository.logCall(conversationId, ui.value.video, ui.value.seconds)
    }

    /** True exactly once after the call ended, so the screen navigates back a single time. */
    fun consumeEnded(): Boolean {
        if (phase != CallPhase.Ended || closeHandled) return false
        closeHandled = true
        return true
    }

    fun toggleMute() {
        ui.update { it.copy(muted = !it.muted) }
        engine?.setMuted(ui.value.muted)
    }

    fun toggleSpeaker() {
        ui.update { it.copy(speaker = !it.speaker) }
        engine?.setSpeaker(ui.value.speaker)
    }

    fun toggleCamera() {
        ui.update { it.copy(cameraOn = !it.cameraOn) }
        val e = engine ?: return
        e.setCameraEnabled(ui.value.cameraOn)
        updateCamera(e)
    }

    fun switchCamera() {
        if (ui.value.cameraOn) engine?.switchCamera()
    }

    override fun onLocalSignal(signal: CallSignal) = repository.sendCallSignal(signal)

    override fun onCleared() = end()

    protected companion object {
        const val RING_TIMEOUT_MS = 45_000L
    }
}

/**
 * Drives a 1-1 call: one offer, one answer, one connection.
 *
 * @param incomingCallId set when the screen was opened for an incoming call.
 */
class CallViewModel(
    repository: ChatRepository,
    conversationId: String,
    video: Boolean,
    calls: CallManager? = null,
    incomingCallId: String? = null,
) : BaseCallViewModel(repository, conversationId, video, calls, incomingCallId) {

    /** Candidates that arrived while the phone was ringing; applied once the offer is accepted. */
    private var pendingIce: List<CallSignal.Ice> = emptyList()
    private var failed = false

    init {
        begin()
    }

    override fun simulate() {
        viewModelScope.launch {
            delay(2600)
            markConnected()
        }
    }

    override fun listenForSignals() {
        pendingIce = calls?.attach(callId).orEmpty()
        viewModelScope.launch {
            repository.callSignals.filter { it.callId == callId }.collect { signal ->
                when (signal) {
                    is CallSignal.Answer -> if (phase == CallPhase.Calling) {
                        ui.update { it.copy(phase = CallPhase.Connecting) }
                        engine?.onRemoteSignal(signal)
                        startTimeout(CONNECT_TIMEOUT_MS)
                    }
                    // More candidates while it is still ringing.
                    is CallSignal.Ice -> if (phase == CallPhase.Incoming) pendingIce = pendingIce + signal else engine?.onRemoteSignal(signal)
                    is CallSignal.End -> finish(notify = false)
                    else -> Unit
                }
            }
        }
    }

    override fun onReady() {
        val e = engine ?: return
        if (incoming == null) {
            viewModelScope.launch {
                openEngine(e, group = false)
                if (phase == CallPhase.Ended) return@launch
                e.connect()
                startTimeout(RING_TIMEOUT_MS)
            }
            return
        }
        viewModelScope.launch {
            openEngine(e, group = false)
            if (phase == CallPhase.Ended) return@launch
            e.onRemoteSignal(CallSignal.Offer(callId, conversationId, incoming.video, incoming.offerSdp, incoming.fromUserId))
            pendingIce.forEach(e::onRemoteSignal)
            pendingIce = emptyList()
            ui.update { it.copy(phase = CallPhase.Connecting) }
            startTimeout(CONNECT_TIMEOUT_MS)
        }
    }

    override fun sayGoodbye() {
        val reason = when {
            failed -> "failed"
            phase == CallPhase.Incoming -> "declined"
            phase == CallPhase.Calling -> "cancelled"
            else -> "hangup"
        }
        repository.sendCallSignal(CallSignal.End(callId, reason))
    }

    override fun onConnected(peerId: String) = markConnected()

    override fun onFailed(peerId: String) {
        failed = true
        finish()
    }

    override fun onRemoteVideo(peerId: String, available: Boolean) = ui.update { it.copy(remoteVideo = available) }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 25_000L
    }
}
