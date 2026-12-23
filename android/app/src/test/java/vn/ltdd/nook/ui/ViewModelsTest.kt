package vn.ltdd.nook.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.ltdd.nook.R
import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallLog
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.ProfileStore
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.remote.MemoryTokenStore
import vn.ltdd.nook.ui.screens.AuthViewModel
import vn.ltdd.nook.ui.screens.ChatViewModel
import vn.ltdd.nook.ui.screens.EditProfileViewModel
import vn.ltdd.nook.ui.screens.GroupMembersViewModel
import vn.ltdd.nook.ui.screens.InboxViewModel
import vn.ltdd.nook.ui.screens.LookupResult
import vn.ltdd.nook.ui.screens.MessageAction
import vn.ltdd.nook.data.Relation
import vn.ltdd.nook.ui.screens.FriendsViewModel
import vn.ltdd.nook.ui.screens.PeopleViewModel
import vn.ltdd.nook.ui.screens.SearchText
import vn.ltdd.nook.ui.screens.TimelineItem
import vn.ltdd.nook.ui.screens.actionsFor

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun repo(scope: CoroutineScope) =
        FakeChatRepository(scope, now = { System.currentTimeMillis() }, simulateReplies = false)

    @Test
    fun `search ignores Vietnamese diacritics`() {
        assertTrue(SearchText.matches("Hồ Ngọc Trâm", "tram"))
        assertTrue(SearchText.matches("Đặng Khánh Linh", "dang khanh"))
        assertFalse(SearchText.matches("Lê Quốc Huy", "hoa"))
    }

    @Test
    fun `auth reports errors for missing input`() = runTest(dispatcher) {
        val vm = AuthViewModel(repo(backgroundScope), signUp = true)
        assertFalse(vm.validate())
        val s = vm.state.value
        assertEquals(R.string.error_name_empty, s.nameError)
        assertEquals(R.string.error_phone_invalid, s.phoneError)
        assertEquals(R.string.error_password_short, s.passwordError)
    }

    @Test
    fun `auth clears errors after a successful sign-in`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        val vm = AuthViewModel(repository, signUp = false)
        vm.onPhone("0901 234 567")
        vm.onPassword("123456")
        vm.submit()
        advanceUntilIdle()
        assertNull(vm.state.value.formError)
        assertEquals("me", repository.currentUser.value?.id)
    }

    @Test
    fun `auth shows a form error for a wrong password`() = runTest(dispatcher) {
        val vm = AuthViewModel(repo(backgroundScope), signUp = false)
        vm.onPhone("0901234567")
        vm.onPassword("000000")
        vm.submit()
        advanceUntilIdle()
        assertEquals(R.string.error_wrong_credentials, vm.state.value.formError)
    }

    @Test
    fun `chats without messages are ordered by when they were created`() {
        val old = vn.ltdd.nook.data.Conversation("a", listOf("me", "u1"), isGroup = false, createdAt = 1_000)
        val fresh = vn.ltdd.nook.data.Conversation("b", listOf("me", "u2"), isGroup = false, createdAt = 9_000)
        val active = vn.ltdd.nook.data.Conversation(
            "c", listOf("me", "u3"), isGroup = false, createdAt = 500,
            lastMessage = vn.ltdd.nook.data.Message("m", "c", "u3", vn.ltdd.nook.data.MessageBody.Text("hi"), sentAt = 5_000),
        )
        assertEquals(listOf("b", "c", "a"), listOf(old, fresh, active).sortedByDescending { it.activityAt }.map { it.id })
    }

    @Test
    fun `inbox splits pinned chats and searches without diacritics`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = InboxViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }
        assertEquals(setOf("c1", "c2", "c3"), vm.state.value.pinned.map { it.id }.toSet())
        assertTrue(vm.state.value.recent.none { it.pinned })

        vm.onQuery("ngoc")
        val s = vm.state.value
        assertTrue(s.searching)
        assertTrue(s.matchedPeople.any { it.id == "u2" })
        assertTrue(s.matchedConversations.any { it.id == "c3" })
    }

    @Test
    fun `chat sends the draft and clears the input`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        val vm = ChatViewModel(repository, "c1")
        backgroundScope.launch { vm.state.collect {} }
        val before = vm.state.value.messages.size
        vm.onDraft("   ")
        vm.sendText()
        assertEquals(before, vm.state.value.messages.size)
        vm.onDraft("  Hello Nook  ")
        vm.sendText()
        advanceUntilIdle()
        assertEquals("", vm.draft.value)
        assertEquals(MessageBody.Text("Hello Nook"), vm.state.value.messages.last().body)
    }

    @Test
    fun `friend lookup by phone - invalid then not found then found`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = PeopleViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }

        vm.onQuery("123")
        vm.lookup()
        assertEquals(LookupResult.InvalidPhone, vm.state.value.lookup)
        vm.onQuery("0900000000")
        vm.lookup()
        assertEquals(LookupResult.NotFound, vm.state.value.lookup)
        vm.onQuery("0888 999 000")
        vm.lookup()
        val found = vm.state.value.lookup as LookupResult.Found
        assertEquals(listOf("u8"), found.users.map { it.id })
    }

    @Test
    fun `asking, taking back, accepting and unfriending`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = FriendsViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }
        fun relation(id: String) = vm.state.value.relationTo(id)

        assertEquals(listOf(Relation.None, Relation.Incoming, Relation.Friend), listOf("u8", "u9", "u1").map(::relation))
        vm.ask("u8")
        assertEquals(Relation.Outgoing, relation("u8"))
        vm.removeRequest("u8")
        assertEquals(Relation.None, relation("u8"))
        vm.accept("u9")
        assertEquals(Relation.Friend, relation("u9"))
        vm.unfriend("u9")
        assertEquals(Relation.None, relation("u9"))
        // Nobody asked: it fails, says so once, and nothing changes.
        vm.accept("u8")
        assertTrue(vm.state.value.failed)
        assertEquals(Relation.None, relation("u8"))
        assertEquals(emptySet<String>(), vm.state.value.busy)
        vm.errorShown()
        assertFalse(vm.state.value.failed)
    }

    @Test
    fun `find by username searches at once, with any part of it`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = PeopleViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }

        vm.onQuery("h")
        vm.lookup()
        assertEquals(LookupResult.InvalidQuery, vm.state.value.lookup)
        vm.onQuery("nobody_here")
        vm.lookup()
        assertEquals(LookupResult.NotFound, vm.state.value.lookup)
        vm.onQuery(" @NgocTram")
        vm.lookup()
        assertEquals(listOf("u8"), (vm.state.value.lookup as LookupResult.Found).users.map { it.id })
    }

    @Test
    fun `typing part of a username suggests people after a short pause`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = PeopleViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }
        fun suggested() = (vm.state.value.lookup as? LookupResult.Found)?.users?.map { it.id }

        vm.onQuery("t")
        assertEquals(LookupResult.Idle, vm.state.value.lookup)
        vm.onQuery("ngọc tr")
        assertEquals(LookupResult.Searching, vm.state.value.lookup)
        advanceTimeBy(301)
        assertEquals(listOf("u8"), suggested())
        // Still matching: stays while the next answer is on its way.
        vm.onQuery("ngoctram")
        assertEquals(listOf("u8"), suggested())
        // Not matching any more: gone at once, and the answer to the older text never comes back.
        vm.onQuery("ngoctramxyz")
        assertEquals(LookupResult.Searching, vm.state.value.lookup)
        advanceTimeBy(301)
        assertEquals(LookupResult.NotFound, vm.state.value.lookup)
        // Phone numbers wait for the button.
        vm.onQuery("0888999000")
        advanceTimeBy(301)
        assertEquals(LookupResult.Idle, vm.state.value.lookup)
    }

    @Test
    fun `call filters split the history`() {
        fun call(direction: CallDirection) = CallLog(direction.name, "c1", direction, video = false, at = 1, durationSec = 0)
        val calls = CallDirection.entries.map(::call)
        fun shown(filter: CallFilter) = calls.filter(filter::accepts).map { it.direction }
        assertEquals(CallDirection.entries.toList(), shown(CallFilter.All))
        assertEquals(listOf(CallDirection.Missed), shown(CallFilter.Missed))
        assertEquals(listOf(CallDirection.Incoming, CallDirection.Declined), shown(CallFilter.Incoming))
        assertEquals(listOf(CallDirection.Outgoing), shown(CallFilter.Outgoing))
    }

    @Test
    fun `calls sit between the messages of their chat`() = runTest(dispatcher) {
        fun message(at: Long) = Message("m$at", "c1", "u1", MessageBody.Text("x"), at)
        fun call(at: Long) = CallLog("k$at", "c1", CallDirection.Incoming, video = false, at = at, durationSec = 1)
        fun merged(messages: List<Message>, calls: List<CallLog>) = TimelineItem.merge(messages, calls).map { it.at }
        assertEquals(listOf(1L, 2L, 3L, 5L), merged(listOf(message(2), message(5)), listOf(call(3), call(1))))
        assertEquals(listOf(4L), merged(emptyList(), listOf(call(4))))
        // The app loads the last 50 messages, so a call older than those has nothing around it.
        assertEquals(100L, merged((100L..149L).map(::message), listOf(call(7), call(120))).first())

        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = ChatViewModel(repository, "c1")
        backgroundScope.launch { vm.state.collect {} }
        val calls = vm.state.value.timeline.filterIsInstance<TimelineItem.Called>().map { it.call.id }
        assertEquals(listOf("k6", "k1"), calls)
        assertEquals(vm.state.value.messages, vm.state.value.timeline.filterIsInstance<TimelineItem.Sent>().map { it.message })
    }

    @Test
    fun `sign-up shows a taken username under its field`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        val vm = AuthViewModel(repository, signUp = true)
        vm.onName("Lan")
        vm.onPhone("0911222333")
        vm.onPassword("123456")
        vm.onUsername("1lan")
        assertFalse(vm.validate())
        assertEquals(R.string.error_username_invalid, vm.state.value.usernameError)
        vm.onUsername("lequochuy")
        vm.submit()
        assertEquals(R.string.error_username_taken, vm.state.value.usernameError)
        assertNull(repository.currentUser.value)
        vm.onUsername("")
        vm.submit()
        assertNotNull(repository.currentUser.value)
    }

    @Test
    fun `edit profile stays open until the username is accepted`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = EditProfileViewModel(repository)
        assertEquals("hoangduong", vm.username.value)
        var saved = 0
        vm.name.value = "Dương"
        vm.onUsername("lequochuy")
        vm.save { saved++ }
        assertEquals(R.string.error_username_taken, vm.usernameError.value)
        assertEquals(0, saved)
        assertEquals("Hoàng Dương", repository.currentUser.value?.name)
        vm.onUsername("@Duong99")
        vm.save { saved++ }
        assertEquals(1, saved)
        assertEquals("duong99" to "Dương", repository.currentUser.value?.let { it.username to it.name })
    }

    @Test
    fun `group needs a name and at least two members`() = runTest(dispatcher) {
        val vm = PeopleViewModel(repo(backgroundScope))
        backgroundScope.launch { vm.state.collect {} }
        vm.onGroupName("Nhom 7")
        vm.toggle("u1")
        var created: String? = null
        assertFalse(vm.createGroup { created = it })
        vm.toggle("u2")
        assertTrue(vm.state.value.canCreateGroup)
        assertTrue(vm.createGroup { created = it })
        assertNotNull(created)
        assertEquals("", vm.state.value.groupName)
    }

    @Test
    fun `adding group members offers only contacts who are not in it`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = GroupMembersViewModel(repository, "c2")
        backgroundScope.launch { vm.state.collect {} }
        assertEquals(setOf("u2", "u4", "u6", "u7"), vm.state.value.candidates.map { it.id }.toSet())
        assertEquals(setOf("me", "u1", "u3", "u5"), vm.state.value.members.map { it.id }.toSet())

        var added = 0
        vm.add { added++ }
        assertEquals("Nothing selected", 0, added)
        vm.toggle("u2")
        vm.toggle("u4")
        vm.toggle("u4")
        vm.add { added++ }
        assertEquals(1, added)
        assertTrue(vm.state.value.members.any { it.id == "u2" })
        assertTrue(vm.state.value.candidates.none { it.id == "u2" })
        assertTrue(vm.state.value.selected.isEmpty())
    }

    @Test
    fun `a failed add keeps the selection`() = runTest(dispatcher) {
        val fake = repo(backgroundScope)
        val offline = object : ChatRepository by fake {
            override suspend fun addMembers(conversationId: String, memberIds: List<String>) = throw java.io.IOException("offline")
        }
        val vm = GroupMembersViewModel(offline, "c2")
        backgroundScope.launch { vm.state.collect {} }
        vm.toggle("u2")
        vm.add { error("not added") }
        assertTrue(vm.state.value.failed)
        assertFalse(vm.state.value.busy)
        assertEquals(setOf("u2"), vm.state.value.selected)
    }

    @Test
    fun `the owner renames a group and removes someone`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = GroupMembersViewModel(repository, "c2")
        backgroundScope.launch { vm.state.collect {} }
        vm.rename("  ")
        assertEquals("Đồ án LTDD", vm.state.value.title)
        vm.rename(" Nhóm 5 ")
        assertEquals("Nhóm 5", vm.state.value.title)
        assertTrue(vm.state.value.canRemove("u1"))
        assertFalse("Leaving is a different action", vm.state.value.canRemove("me"))
        vm.removeMember("u1")
        assertEquals(setOf("me", "u3", "u5"), vm.state.value.members.map { it.id }.toSet())
        assertTrue(vm.state.value.candidates.any { it.id == "u1" })

        val other = GroupMembersViewModel(repository, "c4")
        backgroundScope.launch { other.state.collect {} }
        assertFalse(other.state.value.canRemove("u4"))
        // No way to read the photo here: nothing changes and the screen says so.
        other.setPhoto("content://gone")
        assertTrue(other.state.value.failed)
        other.errorShown()
        assertFalse(other.state.value.failed)
    }

    @Test
    fun `leaving a group closes its screens`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        val app = AppViewModel(repository)
        repository.signIn("0901234567", "123456")
        app.openChat("c2")
        app.navigate(Screen.GroupMembers("c2"))
        GroupMembersViewModel(repository, "c4").leave()
        assertEquals("c2", app.openChatId.value)
        GroupMembersViewModel(repository, "c2").leave()
        assertNull(app.openChatId.value)
        assertEquals(listOf<Screen>(Screen.Home), app.stack.value)
        assertTrue(repository.conversations.value.none { it.id == "c2" })
    }

    @Test
    fun `editing puts the text in the composer and gives the draft back afterwards`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = ChatViewModel(repository, "c1")
        backgroundScope.launch { vm.state.collect {} }
        vm.onDraft("first")
        vm.sendText()
        advanceUntilIdle()
        val sent = vm.state.value.messages.last()
        vm.onDraft("half written")
        vm.startEdit(sent)
        assertEquals("first", vm.draft.value)
        vm.onDraft(" ")
        vm.sendText()
        assertEquals("An empty text is not saved", sent.id, vm.editing.value?.id)
        vm.onDraft("changed ")
        vm.sendText()
        val changed = vm.state.value.messages.last()
        assertEquals(MessageBody.Text("changed") to true, changed.body to changed.edited)
        assertNull(vm.editing.value)
        assertEquals("half written", vm.draft.value)

        vm.startEdit(changed)
        vm.recall(changed.id)
        assertNull(vm.editing.value)
        assertEquals(MessageBody.Recalled, vm.state.value.messages.last().body)
        vm.delete(changed.id)
        assertTrue(vm.state.value.messages.none { it.id == changed.id })
    }

    @Test
    fun `an edit that fails keeps what was typed`() = runTest(dispatcher) {
        val fake = repo(backgroundScope)
        fake.signIn("0901234567", "123456")
        val offline = object : ChatRepository by fake {
            override suspend fun editMessage(conversationId: String, messageId: String, text: String) = throw java.io.IOException("offline")
        }
        val vm = ChatViewModel(offline, "c1")
        backgroundScope.launch { vm.state.collect {} }
        var failures = 0
        backgroundScope.launch { vm.failures.collect { failures++ } }
        vm.startEdit(Message("m", "c1", "me", MessageBody.Text("old"), 1))
        vm.onDraft("new")
        vm.sendText()
        assertEquals(1, failures)
        assertEquals("new", vm.draft.value)
        assertEquals("m", vm.editing.value?.id)
    }

    @Test
    fun `which actions a message offers`() {
        fun actions(body: MessageBody = MessageBody.Text("x"), sender: String = "me", status: MessageStatus = MessageStatus.Sent) =
            Message("m", "c1", sender, body, 1, status).actionsFor("me")
        assertEquals(listOf(MessageAction.Edit, MessageAction.Recall, MessageAction.Delete), actions(status = MessageStatus.Seen))
        assertEquals(listOf(MessageAction.Recall, MessageAction.Delete), actions(MessageBody.Voice(3)))
        assertEquals(listOf(MessageAction.Delete), actions(sender = "u1"))
        assertEquals(listOf(MessageAction.Delete), actions(MessageBody.Recalled))
        assertEquals(listOf(MessageAction.Delete), actions(status = MessageStatus.Failed))
        assertEquals(emptyList<MessageAction>(), actions(status = MessageStatus.Sending))
    }

    @Test
    fun `a signed-in start goes to the inbox without passing the welcome page`() = runTest(dispatcher) {
        val profiles = MemoryTokenStore().apply { saveProfile(User("me", "Lan", "+84901234567", hue = 1f)) }
        val release = CompletableDeferred<Unit>()
        val slow = object : ProfileStore by profiles {
            override suspend fun loadProfile(): User? = release.await().let { profiles.loadProfile() }
        }
        val app = AppViewModel(FakeChatRepository(backgroundScope, simulateReplies = false, profiles = slow))
        val seen = mutableListOf<Screen>()
        backgroundScope.launch { app.stack.collect { seen += it.last() } }
        assertEquals(listOf<Screen>(Screen.Starting), seen)
        release.complete(Unit)
        assertEquals(listOf(Screen.Starting, Screen.Home), seen)
        assertFalse("Back from the inbox leaves the app", app.back())
    }

    @Test
    fun `a signed-out start shows the welcome page`() = runTest(dispatcher) {
        val app = AppViewModel(FakeChatRepository(backgroundScope, simulateReplies = false, profiles = MemoryTokenStore()))
        assertEquals(listOf<Screen>(Screen.Welcome), app.stack.value)
    }

    @Test
    fun `navigation - back closes the chat then returns to the first tab`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        val app = AppViewModel(repository)
        repository.signIn("0901234567", "123456")
        assertEquals(Screen.Home, app.stack.value.last())
        app.selectTab(2)
        app.openChat("c1")
        assertEquals(0, app.tab.value)
        assertEquals("c1", app.openChatId.value)
        assertTrue(app.back())
        assertNull(app.openChatId.value)
        app.selectTab(3)
        assertTrue(app.back())
        assertEquals(0, app.tab.value)
        assertFalse(app.back())
        repository.signOut()
        assertEquals(listOf<Screen>(Screen.Welcome), app.stack.value)
    }
}
