package vn.ltdd.nook.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import vn.ltdd.nook.call.CallEngine
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.Attachment
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.media.AttachmentSource
import vn.ltdd.nook.ui.screens.CallPhase
import vn.ltdd.nook.ui.screens.CallViewModel
import vn.ltdd.nook.ui.screens.ChatViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class CallAndMediaViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `without a call engine the call is simulated and logged on hang up`() = runTest(dispatcher) {
        val repo = FakeChatRepository(backgroundScope, simulateReplies = false)
        val vm = CallViewModel(repo, "c1", video = false)
        assertEquals(CallPhase.Calling, vm.state.value.phase)
        advanceTimeBy(2700)
        assertEquals(CallPhase.Connected, vm.state.value.phase)
        advanceTimeBy(3000)
        val before = repo.calls.value.size
        vm.end()
        assertEquals(CallPhase.Ended, vm.state.value.phase)
        assertEquals(before + 1, repo.calls.value.size)
        assertTrue(vm.consumeEnded())
        assertFalse("navigates back only once", vm.consumeEnded())
    }

    @Test
    fun `outgoing call - offer after permission, answer, connect, remote hang up`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        var engine: FakeEngine? = null
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l).also { engine = it } }
        val vm = CallViewModel(repo, "c1", video = true, calls = manager)

        assertTrue(vm.state.value.needsPermissions)
        vm.onPermissions(true)
        val offer = repo.sent.single() as CallSignal.Offer
        assertEquals("c1", offer.conversationId)
        assertEquals(listOf(SignalingRepo.TURN), engine!!.iceServers)
        assertEquals(offer.callId, manager.activeCallId)

        repo.incoming.emit(CallSignal.Answer(offer.callId, "c1", true, "answer"))
        assertEquals(CallPhase.Connecting, vm.state.value.phase)
        engine!!.listener.onConnected(CallEngine.ONLY_PEER)
        assertEquals(CallPhase.Connected, vm.state.value.phase)

        repo.incoming.emit(CallSignal.End(offer.callId, "hangup"))
        assertEquals(CallPhase.Ended, vm.state.value.phase)
        assertTrue("release" in engine!!.calls)
        assertNull(manager.activeCallId)
        // The other side ended it, so we do not send another end.
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `the camera can be switched while it is on`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        var engine: FakeEngine? = null
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l).also { engine = it } }
        val vm = CallViewModel(repo, "c1", video = true, calls = manager)
        assertFalse("The camera opens with the call", vm.state.value.canSwitchCamera)
        vm.onPermissions(true)
        assertTrue(vm.state.value.canSwitchCamera)
        vm.switchCamera()
        assertEquals(1, engine!!.calls.count { it == "switch" })
        vm.toggleCamera()
        vm.switchCamera()
        assertEquals("Nothing to switch while the camera is off", 1, engine!!.calls.count { it == "switch" })
    }

    @Test
    fun `incoming call - ICE is buffered until the user accepts`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        var engine: FakeEngine? = null
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l).also { engine = it } }
        repo.incoming.emit(CallSignal.Offer("k1", "c1", video = false, sdp = "remote-offer", fromUserId = "u1"))
        repo.incoming.emit(CallSignal.Ice("k1", "0", 0, "candidate"))
        assertEquals("k1", manager.incoming.value?.callId)

        val vm = CallViewModel(repo, "c1", video = false, calls = manager, incomingCallId = "k1")
        assertEquals(CallPhase.Incoming, vm.state.value.phase)
        assertNull("the call screen took the offer", manager.incoming.value)

        vm.accept()
        assertTrue(vm.state.value.needsPermissions)
        vm.onPermissions(true)
        assertEquals(listOf("open", "answer:", "ice:"), engine!!.calls.filterNot { it.startsWith("muted") })
        assertEquals(listOf(SignalingRepo.TURN), engine!!.iceServers)
        assertTrue(repo.sent.single() is CallSignal.Answer)
    }

    @Test
    fun `declining an incoming call tells the caller`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l) }
        repo.incoming.emit(CallSignal.Offer("k2", "c1", video = true, sdp = "s", fromUserId = "u1"))
        val vm = CallViewModel(repo, "c1", video = true, calls = manager, incomingCallId = "k2")
        vm.decline()
        assertEquals(CallSignal.End("k2", "declined"), repo.sent.single())
        assertEquals(CallPhase.Ended, vm.state.value.phase)
    }

    @Test
    fun `a second call while busy is rejected`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l) }
        repo.incoming.emit(CallSignal.Offer("k1", "c1", false, "s", "u1"))
        repo.incoming.emit(CallSignal.Offer("k2", "c2", false, "s", "u2"))
        assertEquals(CallSignal.End("k2", "busy"), repo.sent.single())
        // The first caller hangs up before we answer: the ringing stops.
        repo.incoming.emit(CallSignal.End("k1", "cancelled"))
        assertNull(manager.incoming.value)
    }

    @Test
    fun `a video call goes on without the camera but not without the microphone`() = runTest(dispatcher) {
        val repo = SignalingRepo(backgroundScope)
        var engine: FakeEngine? = null
        val manager = CallManager(repo, backgroundScope) { l -> FakeEngine(l).also { engine = it } }
        val vm = CallViewModel(repo, "c1", video = true, calls = manager)
        vm.onPermissions(granted = true, camera = false)
        assertEquals(false, engine!!.camera)
        assertFalse(vm.state.value.cameraOn)
        assertTrue((repo.sent.single() as CallSignal.Offer).video)
        vm.end()

        val refused = CallViewModel(repo, "c1", video = true, calls = manager)
        refused.onPermissions(granted = false, camera = true)
        assertEquals(CallPhase.Ended, refused.state.value.phase)
    }

    @Test
    fun `picked photos and voice notes are sent as attachments`() = runTest(dispatcher) {
        val repo = FakeChatRepository(backgroundScope, simulateReplies = false)
        repo.signIn("0901234567", "123456")
        val media = object : AttachmentSource {
            var recording = false
            override suspend fun photo(uri: String) = if ("unreadable" in uri) null else Attachment(Attachment.Kind.Photo, "a.jpg", "image/jpeg", 3, uri, 400, 200) { byteArrayOf() }
            override suspend fun file(uri: String) = Attachment(Attachment.Kind.File, "a.pdf", "application/pdf", 9, uri) { byteArrayOf() }
            override fun startRecording(): Boolean { recording = true; return true }
            override suspend fun stopRecording(): Attachment? {
                recording = false
                return Attachment(Attachment.Kind.Voice, "v.m4a", "audio/mp4", 1, "file:///v.m4a", seconds = 4) { byteArrayOf() }
            }
            override fun cancelRecording() { recording = false }
            override fun newCameraUri() = "content://camera/1"
        }
        val vm = ChatViewModel(repo, "c1", media)
        backgroundScope.launch { vm.state.collect {} }

        vm.sendPhotoUris(listOf("content://photo/1", "content://unreadable", "content://photo/2"))
        val photos = repo.messages("c1").first().takeLast(2).map { it.body as MessageBody.Photo }
        assertEquals(listOf("content://photo/1", "content://photo/2"), photos.map { it.url })
        assertEquals(2f, photos[0].aspect, 0.001f)

        vm.toggleRecording()
        assertEquals(0, vm.recording.value)
        advanceTimeBy(2100)
        assertEquals(2, vm.recording.value)
        vm.toggleRecording()
        assertNull(vm.recording.value)
        assertEquals(MessageBody.Voice(4, "file:///v.m4a"), repo.messages("c1").first().last().body)

        vm.toggleRecording()
        vm.cancelRecording()
        assertFalse(media.recording)
        assertNull(vm.recording.value)
    }
}
