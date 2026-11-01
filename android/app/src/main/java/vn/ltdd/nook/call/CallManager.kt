package vn.ltdd.nook.call

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository

/** A call offer waiting for the user to accept or decline. */
data class IncomingCall(val callId: String, val conversationId: String, val video: Boolean, val fromUserId: String, val offerSdp: String)

/**
 * App-wide call coordinator. Watches signaling for incoming offers (the app navigates to the call screen),
 * answers "busy" when a call is already active, and buffers ICE candidates that arrive before the
 * call screen's engine exists.
 *
 * @param engineFactory creates the media engine; null means calls are simulated.
 */
class CallManager(
    private val repository: ChatRepository,
    scope: CoroutineScope,
    private val engineFactory: ((CallEngineListener) -> CallEngine)?,
) {
    private val _incoming = MutableStateFlow<IncomingCall?>(null)
    val incoming: StateFlow<IncomingCall?> = _incoming.asStateFlow()

    /** The call currently on screen, if any. */
    @Volatile var activeCallId: String? = null
        private set

    private val bufferedIce = mutableMapOf<String, MutableList<CallSignal.Ice>>()

    val realCalls: Boolean get() = engineFactory != null && repository.supportsRealCalls

    init {
        scope.launch {
            repository.callSignals.collect { signal ->
                when (signal) {
                    is CallSignal.Offer -> {
                        if (activeCallId != null || _incoming.value != null) {
                            repository.sendCallSignal(CallSignal.End(signal.callId, "busy"))
                        } else {
                            _incoming.value = IncomingCall(signal.callId, signal.conversationId, signal.video, signal.fromUserId, signal.sdp)
                        }
                    }
                    is CallSignal.Ice -> if (signal.callId != activeCallId) {
                        bufferedIce.getOrPut(signal.callId) { mutableListOf() } += signal
                    }
                    // The caller gave up before we answered.
                    is CallSignal.End -> if (_incoming.value?.callId == signal.callId && activeCallId != signal.callId) {
                        _incoming.value = null
                        bufferedIce.remove(signal.callId)
                    }
                    is CallSignal.Answer -> Unit
                }
            }
        }
    }

    fun createEngine(listener: CallEngineListener): CallEngine? = if (realCalls) engineFactory?.invoke(listener) else null

    /** The call screen took over [callId]: returns ICE candidates received so far. */
    fun attach(callId: String): List<CallSignal.Ice> {
        activeCallId = callId
        if (_incoming.value?.callId == callId) _incoming.value = null
        return bufferedIce.remove(callId).orEmpty()
    }

    fun detach(callId: String) {
        if (activeCallId == callId) activeCallId = null
        bufferedIce.remove(callId)
    }

    /** Looks up a pending offer (the call screen is created from its id). */
    fun pending(callId: String): IncomingCall? = _incoming.value?.takeIf { it.callId == callId }
}
