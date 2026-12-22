package vn.ltdd.nook.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.ProfileStore
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.remote.MemoryTokenStore
import vn.ltdd.nook.ui.screens.AuthViewModel
import vn.ltdd.nook.ui.screens.ChatViewModel
import vn.ltdd.nook.ui.screens.EditProfileViewModel
import vn.ltdd.nook.ui.screens.GroupMembersViewModel
import vn.ltdd.nook.ui.screens.InboxViewModel
import vn.ltdd.nook.ui.screens.LookupResult
import vn.ltdd.nook.ui.screens.PeopleViewModel
import vn.ltdd.nook.ui.screens.SearchText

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
        assertEquals("u8", found.user.id)
        assertFalse(found.isContact)
        vm.addContact("u8")
        assertTrue((vm.state.value.lookup as LookupResult.Found).isContact)
    }

    @Test
    fun `friend lookup by username`() = runTest(dispatcher) {
        val repository = repo(backgroundScope)
        repository.signIn("0901234567", "123456")
        val vm = PeopleViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }

        vm.onQuery("hồ")
        vm.lookup()
        assertEquals(LookupResult.InvalidUsername, vm.state.value.lookup)
        vm.onQuery("nobody_here")
        vm.lookup()
        assertEquals(LookupResult.NotFound, vm.state.value.lookup)
        vm.onQuery(" @HoNgocTram")
        vm.lookup()
        assertEquals("u8", (vm.state.value.lookup as LookupResult.Found).user.id)
        vm.addContact("u8")
        assertTrue(vm.state.value.contacts.any { it.id == "u8" })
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
        assertFalse(vm.state.value.adding)
        assertEquals(setOf("u2"), vm.state.value.selected)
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
