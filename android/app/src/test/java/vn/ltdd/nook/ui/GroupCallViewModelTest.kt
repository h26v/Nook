package vn.ltdd.nook.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.ui.screens.CallParticipant
import vn.ltdd.nook.ui.screens.CallPhase
import vn.ltdd.nook.ui.screens.GroupCallViewModel
import vn.ltdd.nook.ui.screens.callGridColumns

@OptIn(ExperimentalCoroutinesApi::class)
class GroupCallViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Signed in as "me"; "a..." sorts before it and "z..." after it, which decides who repairs a connection first. */
    private class Setup(scope: TestScope) {
        val repo = SignalingRepo(scope.backgroundScope)
        var engine: FakeEngine? = null
        val manager = CallManager(repo, scope.backgroundScope) { l -> FakeEngine(l).also { engine = it } }

        suspend fun signIn() = apply { repo.signIn("0901234567", "123456") }
        val me get() = repo.currentUser.value!!.id
        fun offers(to: String) = engine!!.calls.count { it == "offer:$to" }

        /** Starts a call and lets the server answer with [others] already in it. */
        suspend fun call(video: Boolean = false, liveCallId: String? = null, vararg others: String): Pair<GroupCallViewModel, String> {
            val vm = GroupCallViewModel(repo, GROUP, video, manager)
            vm.onPermissions(true)
            val join = repo.sent.single() as CallSignal.Join
            val callId = liveCallId ?: join.callId
            repo.incoming.emit(CallSignal.Participants(callId, join.callId, GROUP, video, others.toList()))
            return vm to callId
        }
    }

    @Test
    fun `without a call engine people join one after another`() = runTest(dispatcher) {
        val repo = FakeChatRepository(backgroundScope, simulateReplies = false)
        repo.signIn("0901234567", "123456")
        val group = repo.conversations.value.first { it.isGroup }
        val vm = GroupCallViewModel(repo, group.id, video = true)
        assertEquals(CallPhase.Calling, vm.state.value.phase)
        advanceTimeBy(1600)
        assertEquals(CallPhase.Connected, vm.state.value.phase)
        assertEquals(1, vm.state.value.participants.size)
        advanceTimeBy(10_000)
        assertEquals((group.memberIds - repo.currentUser.value!!.id).take(5), vm.state.value.participants.map { it.userId })
        vm.end()
        assertTrue(vm.consumeEnded())
    }

    @Test
    fun `starting a call - rings alone, then waits for the offer of whoever joins`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val (vm, callId) = s.call()
        assertEquals(CallPhase.Calling, vm.state.value.phase)
        assertEquals("openGroup", s.engine!!.calls.first())

        s.repo.incoming.emit(CallSignal.Joined(callId, "zoe"))
        assertEquals(CallPhase.Connecting, vm.state.value.phase)
        assertEquals("The newcomer offers, not us", 0, s.offers("zoe"))
        s.repo.incoming.emit(CallSignal.Offer(callId, GROUP, false, "sdp", "zoe", peerId = "zoe"))
        assertTrue("answer:zoe" in s.engine!!.calls)
        s.engine!!.listener.onConnected("zoe")
        assertEquals(CallPhase.Connected, vm.state.value.phase)
        assertEquals(listOf(CallParticipant("zoe", connected = true)), vm.state.value.participants)

        s.engine!!.listener.onRemoteVideo("zoe", true)
        assertTrue(vm.state.value.participants.single().video)
        vm.end()
        assertEquals(CallSignal.Leave(callId), s.repo.sent.last())
        assertTrue("release" in s.engine!!.calls)
        assertNull(s.manager.activeCallId)
    }

    @Test
    fun `calling a group with a call running joins that call and offers to everyone in it`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val (vm, _) = s.call(liveCallId = "live", others = arrayOf("ann", "zoe"))
        assertEquals("live", s.manager.activeCallId)
        assertEquals(1, s.offers("ann"))
        assertEquals(1, s.offers("zoe"))
        s.repo.incoming.emit(CallSignal.Answer("live", GROUP, false, "sdp", "ann", peerId = "ann"))
        assertTrue("answered:ann" in s.engine!!.calls)

        s.repo.incoming.emit(CallSignal.Left("live", "ann"))
        assertTrue("disconnect:ann" in s.engine!!.calls)
        assertEquals(listOf("zoe"), vm.state.value.participants.map { it.userId })
        vm.end()
        assertEquals(CallSignal.Leave("live"), s.repo.sent.last())
    }

    @Test
    fun `joining a video call with the voice button keeps the camera off`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val vm = GroupCallViewModel(s.repo, GROUP, video = false, calls = s.manager)
        vm.onPermissions(granted = true, camera = false)
        val join = s.repo.sent.single() as CallSignal.Join
        s.repo.incoming.emit(CallSignal.Participants("live", join.callId, GROUP, video = true, userIds = listOf("ann")))
        assertTrue(vm.state.value.video)
        assertFalse(vm.state.value.cameraOn)
        assertEquals(false, s.engine!!.camera)
    }

    @Test
    fun `a lost connection is repaired, first by the smaller id`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val small = "!" + s.me
        val large = s.me + "z"
        val (vm, _) = s.call(others = arrayOf(small, large))
        listOf(small, large).forEach { s.engine!!.listener.onConnected(it) }
        listOf(small, large).forEach { s.engine!!.listener.onFailed(it) }
        assertTrue(vm.state.value.participants.none { it.connected })
        advanceTimeBy(100)
        assertEquals("We go first", 2, s.offers(large))
        assertEquals("They go first", 1, s.offers(small))
        advanceTimeBy(7000)
        assertEquals("Nothing came, so we step in", 2, s.offers(small))
        vm.end()
    }

    @Test
    fun `when both sides offer at once only the offer of the smaller id is answered`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val small = "!" + s.me
        val large = s.me + "z"
        val (vm, callId) = s.call(others = arrayOf(small, large))
        listOf(small, large).forEach { s.repo.incoming.emit(CallSignal.Offer(callId, GROUP, false, "sdp", it, peerId = it)) }
        assertTrue("answer:$small" in s.engine!!.calls)
        assertFalse("answer:$large" in s.engine!!.calls)
        vm.end()
    }

    @Test
    fun `after a network loss only people who are not connected get a new offer`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val (vm, callId) = s.call(others = arrayOf("ann", "bob"))
        listOf("ann", "bob").forEach { s.engine!!.listener.onConnected(it) }
        s.repo.incoming.emit(CallSignal.Participants(callId, callId, GROUP, false, listOf("ann", "cat")))
        assertEquals(listOf("ann", "cat"), vm.state.value.participants.map { it.userId })
        assertEquals(1, s.offers("ann"))
        assertEquals(1, s.offers("cat"))
        assertEquals("The media is opened once", 1, s.engine!!.calls.count { it == "openGroup" })
        vm.end()
    }

    @Test
    fun `nobody answers or everybody leaves - the call ends by itself`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val (vm, callId) = s.call()
        advanceTimeBy(44_000)
        s.repo.incoming.emit(CallSignal.Joined(callId, "ann"))
        advanceTimeBy(5_000)
        assertEquals("Joining at the last moment is not cut off", CallPhase.Connecting, vm.state.value.phase)
        s.engine!!.listener.onConnected("ann")
        s.repo.incoming.emit(CallSignal.Left(callId, "ann"))
        advanceTimeBy(40_000)
        assertEquals("Others may still come", CallPhase.Connected, vm.state.value.phase)
        advanceTimeBy(6_000)
        assertEquals(CallPhase.Ended, vm.state.value.phase)
        assertEquals(CallSignal.Leave(callId), s.repo.sent.last())
    }

    @Test
    fun `a full call is reported`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val vm = GroupCallViewModel(s.repo, GROUP, video = false, calls = s.manager)
        vm.onPermissions(true)
        s.repo.incoming.emit(CallSignal.End((s.repo.sent.single() as CallSignal.Join).callId, "full"))
        assertEquals(CallPhase.Ended, vm.state.value.phase)
        assertTrue(vm.state.value.full)
        assertEquals("Nobody to tell", 1, s.repo.sent.size)
    }

    @Test
    fun `an incoming group call rings, and can be declined or answered`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        s.repo.incoming.emit(CallSignal.Ring("k1", GROUP, true, "ann"))
        assertTrue(s.manager.incoming.value!!.group)
        val declined = GroupCallViewModel(s.repo, GROUP, video = true, calls = s.manager, incomingCallId = "k1")
        assertEquals(CallPhase.Incoming, declined.state.value.phase)
        assertEquals("ann", declined.callerId)
        declined.decline()
        assertEquals(CallSignal.Decline("k1"), s.repo.sent.single())

        s.repo.sent.clear()
        s.repo.incoming.emit(CallSignal.Ring("k2", GROUP, true, "ann"))
        val answered = GroupCallViewModel(s.repo, GROUP, video = true, calls = s.manager, incomingCallId = "k2")
        answered.accept()
        assertTrue(answered.state.value.needsPermissions)
        answered.onPermissions(true)
        assertEquals(CallSignal.Join("k2", GROUP, true), s.repo.sent.single())
        assertEquals(CallPhase.Connecting, answered.state.value.phase)
        answered.end()
    }

    @Test
    fun `ringing stops when answered on another phone, cancelled or ignored`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        suspend fun ring(id: String): GroupCallViewModel {
            s.repo.incoming.emit(CallSignal.Ring(id, GROUP, false, "ann"))
            return GroupCallViewModel(s.repo, GROUP, video = false, calls = s.manager, incomingCallId = id)
        }
        val elsewhere = ring("k1")
        s.repo.incoming.emit(CallSignal.Joined("k1", s.me))
        assertEquals(CallPhase.Ended, elsewhere.state.value.phase)
        val cancelled = ring("k2")
        s.repo.incoming.emit(CallSignal.End("k2", "cancelled"))
        assertEquals(CallPhase.Ended, cancelled.state.value.phase)
        val ignored = ring("k3")
        advanceTimeBy(46_000)
        assertEquals(CallPhase.Ended, ignored.state.value.phase)
        assertTrue("Not answering is not a refusal", s.repo.sent.isEmpty())
    }

    @Test
    fun `the call is handed over when we join from another phone`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        val (vm, callId) = s.call(others = arrayOf("ann"))
        s.engine!!.listener.onConnected("ann")
        s.repo.incoming.emit(CallSignal.Joined(callId, s.me))
        assertEquals(CallPhase.Ended, vm.state.value.phase)
        assertTrue("Leaving would throw the other phone out too", s.repo.sent.none { it is CallSignal.Leave })
    }

    @Test
    fun `the notification stops ringing on its own and a busy phone does not ring`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        s.repo.incoming.emit(CallSignal.Ring("k1", GROUP, false, "ann"))
        s.repo.incoming.emit(CallSignal.Ring("k2", "other", false, "ann"))
        assertEquals("k1", s.manager.incoming.value?.callId)
        assertTrue(s.repo.sent.isEmpty())
        advanceTimeBy(46_000)
        assertNull(s.manager.incoming.value)

        s.repo.incoming.emit(CallSignal.Ring("k3", GROUP, false, "ann"))
        s.manager.decline("k3")
        assertEquals(CallSignal.Decline("k3"), s.repo.sent.single())
        assertNull(s.manager.incoming.value)
    }

    @Test
    fun `an offer between participants never rings`() = runTest(dispatcher) {
        val s = Setup(this).signIn()
        s.repo.incoming.emit(CallSignal.Offer("k1", GROUP, false, "sdp", "ann", peerId = "ann"))
        assertNull(s.manager.incoming.value)
        assertTrue(s.repo.sent.isEmpty())
    }

    @Test
    fun `tiles are laid out for the shape of the screen`() {
        fun columns(width: Float, height: Float) = (1..6).map { callGridColumns(it, width, height) }
        assertEquals("Phone, upright", listOf(1, 1, 2, 2, 2, 2), columns(363f, 520f))
        assertEquals("Phone on its side", listOf(1, 2, 3, 4, 5, 6), columns(680f, 180f))
        assertEquals("Tablet on its side", listOf(1, 2, 3, 2, 3, 3), columns(1200f, 600f))
    }

    private companion object {
        const val GROUP = "g1"
    }
}
