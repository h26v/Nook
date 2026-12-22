package vn.ltdd.nook.call

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository

/** A ringing call waiting for the user to accept or decline. [offerSdp] is only set for a 1-1 call. */
data class IncomingCall(
    val callId: String,
    val conversationId: String,
    val video: Boolean,
    val fromUserId: String,
    val offerSdp: String = "",
    val group: Boolean = false,
)

/**
 * App-wide call coordinator. Watches signaling for incoming calls (the app navigates to the call screen),
 * answers "busy" when a call is already active, and buffers ICE candidates that arrive before the
 * call screen's engine exists.
 *
 * @param engineFactory creates the media engine; null means calls are simulated.
 */
class CallManager(
    private val repository: ChatRepository,
    private val scope: CoroutineScope,
    private val engineFactory: ((CallEngineListener) -> CallEngine)?,
) {
    private val _incoming = MutableStateFlow<IncomingCall?>(null)
    val incoming: StateFlow<IncomingCall?> = _incoming.asStateFlow()

    /** The call currently on screen, if any. */
    @Volatile var activeCallId: String? = null
        private set

    private val _active = MutableStateFlow<String?>(null)

    /** True while a call rings or is on screen; the Activity may then show over the lock screen. */
    val inCall: StateFlow<Boolean> = combine(_incoming, _active) { ringing, active -> ringing != null || active != null }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val bufferedIce = mutableMapOf<String, MutableList<CallSignal.Ice>>()
    private var ringTimeout: Job? = null

    val realCalls: Boolean get() = engineFactory != null && repository.supportsRealCalls

    init {
        scope.launch {
            repository.callSignals.collect { signal ->
                when (signal) {
                    // Between participants of a group call; only their call screen cares.
                    is CallSignal.Offer -> if (signal.peerId.isEmpty()) {
                        if (activeCallId != null || _incoming.value != null) {
                            repository.sendCallSignal(CallSignal.End(signal.callId, "busy"))
                        } else {
                            _incoming.value = IncomingCall(signal.callId, signal.conversationId, signal.video, signal.fromUserId, signal.sdp)
                        }
                    }
                    is CallSignal.Ice -> if (signal.callId != activeCallId && signal.peerId.isEmpty()) {
                        bufferedIce.getOrPut(signal.callId) { mutableListOf() } += signal
                    }
                    // Busy phones let a group call ring out: the others can talk without us, and it shows as missed.
                    is CallSignal.Ring -> if (activeCallId == null && _incoming.value == null) {
                        _incoming.value = IncomingCall(signal.callId, signal.conversationId, signal.video, signal.fromUserId, group = true)
                        ringTimeout = scope.launch {
                            delay(GROUP_RING_MS)
                            stopRinging(signal.callId)
                        }
                    }
                    // The caller gave up before we answered.
                    is CallSignal.End -> stopRinging(signal.callId)
                    // Answered on another phone of ours.
                    is CallSignal.Joined -> if (signal.userId == repository.currentUser.value?.id) stopRinging(signal.callId)
                    else -> Unit
                }
            }
        }
    }

    private fun stopRinging(callId: String) {
        if (_incoming.value?.callId != callId) return
        ringTimeout?.cancel()
        _incoming.value = null
        bufferedIce.remove(callId)
    }

    fun createEngine(listener: CallEngineListener): CallEngine? = if (realCalls) engineFactory?.invoke(listener) else null

    /** The call screen took over [callId]: returns ICE candidates received so far. */
    fun attach(callId: String): List<CallSignal.Ice> {
        activeCallId = callId
        _active.value = callId
        if (_incoming.value?.callId == callId) {
            ringTimeout?.cancel()
            _incoming.value = null
        }
        return bufferedIce.remove(callId).orEmpty()
    }

    fun detach(callId: String) {
        if (activeCallId == callId) {
            activeCallId = null
            _active.value = null
        }
        bufferedIce.remove(callId)
    }

    /** Declines a ringing call without opening the app (the "Decline" button of the call notification). */
    fun decline(callId: String) {
        val call = pending(callId) ?: return
        repository.sendCallSignal(if (call.group) CallSignal.Decline(callId) else CallSignal.End(callId, "declined"))
        stopRinging(callId)
    }

    /** Looks up a pending offer (the call screen is created from its id). */
    fun pending(callId: String): IncomingCall? = _incoming.value?.takeIf { it.callId == callId }

    companion object {
        /** How long a group call rings. A 1-1 call rings until the caller gives up. */
        const val GROUP_RING_MS = 45_000L
    }
}
