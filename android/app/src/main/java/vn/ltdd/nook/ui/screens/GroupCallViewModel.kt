package vn.ltdd.nook.ui.screens

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository

/**
 * Drives a group call. The back end keeps the list of who is in it; every phone connects to every other one.
 * Whoever joins sends an offer to everyone already there, so two phones never offer to each other at once,
 * except when a lost connection is being repaired (see [repair]).
 *
 * @param incomingCallId set when the screen was opened because the group call is ringing.
 */
class GroupCallViewModel(
    repository: ChatRepository,
    conversationId: String,
    video: Boolean,
    calls: CallManager? = null,
    incomingCallId: String? = null,
) : BaseCallViewModel(repository, conversationId, video, calls, incomingCallId) {

    /** How the connection to one participant is going. */
    private class Link {
        var attempts = 0
        /** We sent an offer and wait for the answer. */
        var offering = false
        var repair: Job? = null
    }

    private val links = mutableMapOf<String, Link>()
    private val meId get() = repository.currentUser.value?.id.orEmpty()
    private var joined = false
    private var opened = false
    private var alone: Job? = null

    init {
        begin()
    }

    /** Offline demo: people pick up one after another. */
    override fun simulate() {
        val others = repository.conversations.value.firstOrNull { it.id == conversationId }?.memberIds.orEmpty() - meId.ifEmpty { "me" }
        viewModelScope.launch {
            others.take(MAX_OTHERS).forEach { userId ->
                delay(1500)
                ui.update { it.copy(participants = it.participants + CallParticipant(userId, connected = true, video = it.video)) }
                markConnected()
            }
        }
    }

    override fun listenForSignals() {
        calls?.attach(callId)
        if (phase == CallPhase.Incoming) {
            viewModelScope.launch {
                delay(CallManager.GROUP_RING_MS)
                // Not a refusal: the others can still be joined by calling the group.
                if (phase == CallPhase.Incoming) finish(notify = false)
            }
        }
        viewModelScope.launch {
            repository.callSignals.collect { signal ->
                if (signal is CallSignal.Participants) {
                    if (signal.requestId == callId || signal.callId == callId) onParticipants(signal)
                } else if (signal.callId == callId) {
                    onSignal(signal)
                }
            }
        }
    }

    override fun onReady() {
        joined = true
        if (phase == CallPhase.Incoming) ui.update { it.copy(phase = CallPhase.Connecting) }
        repository.sendCallSignal(CallSignal.Join(callId, conversationId, ui.value.video))
        startTimeout(RING_TIMEOUT_MS)
    }

    /** We are in. Also sent again after a network loss, with whoever is in the call by then. */
    private suspend fun onParticipants(signal: CallSignal.Participants) {
        if (!joined || phase == CallPhase.Ended) return
        // Someone else had already started a call here: this is now that call.
        callId = signal.callId
        calls?.attach(callId)
        ui.update { it.copy(video = signal.video, cameraOn = it.cameraOn && signal.video) }
        if (!opened) {
            opened = true
            engine?.let { openEngine(it, group = true) }
            if (phase == CallPhase.Ended) return
        }
        (ui.value.participants.map { it.userId } - signal.userIds.toSet()).forEach(::remove)
        (signal.userIds - meId).forEach { userId ->
            add(userId)
            if (participant(userId)?.connected != true) offerTo(userId)
        }
    }

    private fun onSignal(signal: CallSignal) {
        when (signal) {
            is CallSignal.Joined -> when {
                signal.userId != meId -> {
                    add(signal.userId)
                    links[signal.userId]?.offering = false
                    // They will send us an offer. If it gets lost, we send one.
                    if (participant(signal.userId)?.connected != true) repair(signal.userId, OFFER_TIMEOUT_MS)
                }
                // Another phone of ours answered, or took over the call. This phone never hears of its own join.
                else -> finish(notify = false)
            }
            is CallSignal.Left -> remove(signal.userId)
            is CallSignal.End -> finish(notify = false, full = signal.reason == "full")
            is CallSignal.Offer -> onOffer(signal)
            is CallSignal.Answer -> {
                links[signal.peerId]?.offering = false
                engine?.onRemoteSignal(signal)
            }
            is CallSignal.Ice -> engine?.onRemoteSignal(signal)
            else -> Unit
        }
    }

    private fun onOffer(offer: CallSignal.Offer) {
        if (!opened) return
        val from = offer.peerId
        add(from)
        val link = links.getOrPut(from, ::Link)
        // Both sides repairing at once: the offer of the smaller id wins, so exactly one is answered.
        if (link.offering && meId < from) return
        link.offering = false
        ui.update { s -> s.copy(participants = s.participants.map { if (it.userId == from) it.copy(connected = false, video = false) else it }) }
        engine?.onRemoteSignal(offer)
        repair(from, OFFER_TIMEOUT_MS)
    }

    private fun offerTo(userId: String) {
        val link = links.getOrPut(userId, ::Link)
        link.attempts++
        link.offering = true
        engine?.connect(userId)
        repair(userId, OFFER_TIMEOUT_MS)
    }

    /** Offers (again) to [userId] unless they are connected by then. */
    private fun repair(userId: String, after: Long) {
        val link = links.getOrPut(userId, ::Link)
        link.repair?.cancel()
        link.repair = viewModelScope.launch {
            delay(after)
            if (participant(userId)?.connected == false && link.attempts < MAX_ATTEMPTS) offerTo(userId)
        }
    }

    private fun participant(userId: String) = ui.value.participants.firstOrNull { it.userId == userId }

    private fun add(userId: String) {
        if (participant(userId) != null) return
        alone?.cancel()
        ui.update { s ->
            s.copy(
                participants = s.participants + CallParticipant(userId),
                phase = if (s.phase == CallPhase.Calling) CallPhase.Connecting else s.phase,
            )
        }
        // Somebody picked up: from here on the time is for connecting to them.
        if (phase == CallPhase.Connecting) startTimeout(RING_TIMEOUT_MS)
    }

    private fun remove(userId: String) {
        links.remove(userId)?.repair?.cancel()
        engine?.disconnect(userId)
        ui.update { s -> s.copy(participants = s.participants.filter { it.userId != userId }) }
        if (ui.value.participants.isNotEmpty() || !joined) return
        // Others may still answer or come back, but nobody should be left waiting forever.
        alone?.cancel()
        alone = viewModelScope.launch {
            delay(RING_TIMEOUT_MS)
            finish()
        }
    }

    override fun sayGoodbye() {
        repository.sendCallSignal(if (joined) CallSignal.Leave(callId) else CallSignal.Decline(callId))
    }

    override fun onConnected(peerId: String) {
        links[peerId]?.let {
            it.attempts = 0
            it.offering = false
            it.repair?.cancel()
        }
        update(peerId) { it.copy(connected = true) }
        markConnected()
    }

    override fun onFailed(peerId: String) {
        if (participant(peerId) == null) return
        links[peerId]?.offering = false
        update(peerId) { it.copy(connected = false, video = false) }
        // Both sides notice; the smaller id goes first and the other one only steps in if that did not help.
        repair(peerId, if (meId < peerId) 0 else REPAIR_BACKUP_MS)
    }

    override fun onRemoteVideo(peerId: String, available: Boolean) = update(peerId) { it.copy(video = available) }

    private fun update(userId: String, change: (CallParticipant) -> CallParticipant) =
        ui.update { s -> s.copy(participants = s.participants.map { if (it.userId == userId) change(it) else it }) }

    private companion object {
        /** The back end lets 6 people in. */
        const val MAX_OTHERS = 5
        const val MAX_ATTEMPTS = 3
        const val OFFER_TIMEOUT_MS = 15_000L
        const val REPAIR_BACKUP_MS = 6_000L
    }
}
