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
    /** We are calling; the other phone is ringing. */
    Calling,
    /** Answered, media is connecting. */
    Connecting,
    Connected,
    Ended,
}

data class CallUiState(
    val phase: CallPhase = CallPhase.Calling,
    val seconds: Int = 0,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val cameraOn: Boolean = true,
    val remoteVideo: Boolean = false,
    /** Our camera is open; without one the self view shows the avatar. */
    val localVideo: Boolean = false,
    val canSwitchCamera: Boolean = false,
    /** The screen should ask for microphone (and camera) permission, then call [CallViewModel.onPermissions]. */
    val needsPermissions: Boolean = false,
) {
    val connected: Boolean get() = phase == CallPhase.Connected
}

/**
 * Drives one call screen. With a [CallManager] whose back end supports calls, it runs a real WebRTC call
 * with signaling over the WebSocket; otherwise (fake back end, unit tests) it simulates ringing then connecting.
 * Everything lives in the ViewModel, so rotating the phone keeps the call and its timer.
 *
 * @param incomingCallId set when the screen was opened for an incoming call.
 */
class CallViewModel(
    private val repository: ChatRepository,
    val conversationId: String,
    val video: Boolean,
    private val calls: CallManager? = null,
    incomingCallId: String? = null,
) : ViewModel(), CallEngineListener {

    private val offer = incomingCallId?.let { calls?.pending(it) }
    private val callId: String = incomingCallId ?: UUID.randomUUID().toString()
    private val engine: CallEngine? = calls?.createEngine(this)
    val videoSurfaces get() = engine?.video

    private val _state = MutableStateFlow(
        CallUiState(
            phase = if (offer != null) CallPhase.Incoming else CallPhase.Calling,
            cameraOn = video,
            speaker = video,
            needsPermissions = engine != null && offer == null,
        ),
    )
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private var ticker: Job? = null
    private var timeout: Job? = null
    private var closeHandled = false
    private var logged = false
    private var pendingIce: List<CallSignal.Ice> = emptyList()

    init {
        when {
            engine == null -> simulate()
            incomingCallId != null && offer == null -> finish(sendEnd = null) // The caller already hung up.
            else -> listenForSignals()
        }
    }

    private fun simulate() {
        viewModelScope.launch {
            delay(2600)
            onConnected()
        }
    }

    private fun listenForSignals() {
        val buffered = calls?.attach(callId).orEmpty()
        viewModelScope.launch {
            repository.callSignals.filter { it.callId == callId }.collect { signal ->
                when (signal) {
                    is CallSignal.Answer -> if (_state.value.phase == CallPhase.Calling) {
                        _state.update { it.copy(phase = CallPhase.Connecting) }
                        engine?.onRemoteSignal(signal)
                    }
                    is CallSignal.Ice -> engine?.onRemoteSignal(signal)
                    is CallSignal.End -> finish(sendEnd = null)
                    is CallSignal.Offer -> Unit
                }
            }
        }
        // Candidates that arrived while the phone was ringing; applied once the offer is accepted.
        pendingIce = buffered
    }

    /** Result of the permission request made by the screen. */
    fun onPermissions(granted: Boolean) {
        _state.update { it.copy(needsPermissions = false) }
        val e = engine ?: return
        if (!granted) {
            finish(sendEnd = if (offer != null) "declined" else null)
            return
        }
        if (offer != null) _state.update { it.copy(phase = CallPhase.Connecting) }
        viewModelScope.launch {
            // TURN credentials are short-lived, so they are fetched for each call.
            val iceServers = repository.iceServers()
            if (_state.value.phase == CallPhase.Ended) return@launch
            if (offer != null) {
                e.accept(callId, conversationId, video, offer.offerSdp, iceServers)
                pendingIce.forEach(e::onRemoteSignal)
                pendingIce = emptyList()
                startTimeout(CONNECT_TIMEOUT_MS)
            } else {
                e.startOutgoing(callId, conversationId, video, iceServers)
                startTimeout(RING_TIMEOUT_MS)
            }
            _state.update { it.copy(localVideo = e.hasLocalVideo, canSwitchCamera = e.canSwitchCamera) }
        }
    }

    /** Incoming call: the user tapped accept. Permissions are asked first. */
    fun accept() {
        if (_state.value.phase != CallPhase.Incoming) return
        _state.update { it.copy(needsPermissions = true) }
    }

    fun decline() = finish(sendEnd = "declined")

    /** The user hung up (or left the screen). */
    fun end() {
        val phase = _state.value.phase
        if (phase == CallPhase.Ended) return
        finish(sendEnd = when (phase) {
            CallPhase.Incoming -> "declined"
            CallPhase.Calling -> "cancelled"
            else -> "hangup"
        })
    }

    private fun startTimeout(ms: Long) {
        timeout?.cancel()
        timeout = viewModelScope.launch {
            delay(ms)
            if (_state.value.phase != CallPhase.Connected) finish(sendEnd = "cancelled")
        }
    }

    private fun finish(sendEnd: String?) {
        if (_state.value.phase == CallPhase.Ended) return
        ticker?.cancel()
        timeout?.cancel()
        if (engine != null && sendEnd != null) repository.sendCallSignal(CallSignal.End(callId, sendEnd))
        engine?.release()
        calls?.detach(callId)
        if (!logged) {
            logged = true
            repository.logCall(conversationId, video, _state.value.seconds)
        }
        _state.update { it.copy(phase = CallPhase.Ended) }
    }

    /** True exactly once after the call ended, so the screen navigates back a single time. */
    fun consumeEnded(): Boolean {
        if (_state.value.phase != CallPhase.Ended || closeHandled) return false
        closeHandled = true
        return true
    }

    fun toggleMute() {
        _state.update { it.copy(muted = !it.muted) }
        engine?.setMuted(_state.value.muted)
    }

    fun toggleSpeaker() {
        _state.update { it.copy(speaker = !it.speaker) }
        engine?.setSpeaker(_state.value.speaker)
    }

    fun toggleCamera() {
        _state.update { it.copy(cameraOn = !it.cameraOn) }
        engine?.setCameraEnabled(_state.value.cameraOn)
    }

    fun switchCamera() {
        if (_state.value.cameraOn) engine?.switchCamera()
    }

    // CallEngineListener (main thread)

    override fun onLocalSignal(signal: CallSignal) = repository.sendCallSignal(signal)

    override fun onConnected() {
        if (_state.value.phase == CallPhase.Connected || _state.value.phase == CallPhase.Ended) return
        timeout?.cancel()
        _state.update { it.copy(phase = CallPhase.Connected) }
        ticker = viewModelScope.launch {
            while (true) {
                delay(1000)
                _state.update { it.copy(seconds = it.seconds + 1) }
            }
        }
    }

    override fun onFailed() = finish(sendEnd = "failed")

    override fun onRemoteVideo(available: Boolean) = _state.update { it.copy(remoteVideo = available) }

    override fun onCleared() = end()

    private companion object {
        const val RING_TIMEOUT_MS = 45_000L
        const val CONNECT_TIMEOUT_MS = 25_000L
    }
}
