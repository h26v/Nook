package vn.ltdd.nook.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeChatRepositoryTest {

    private fun runRepo(block: suspend (FakeChatRepository) -> Unit) = runTest {
        block(FakeChatRepository(backgroundScope, now = { 1_700_000_000_000L }, simulateReplies = false))
    }

    @Test
    fun `signs in with the demo account`() = runRepo { repo ->
        val result = repo.signIn("0901 234 567", "123456")
        assertTrue(result is AuthResult.Success)
        assertEquals("+84901234567", repo.currentUser.value?.phone)
    }

    @Test
    fun `stays signed in across restarts until signing out`() = runTest {
        val profiles = vn.ltdd.nook.data.remote.MemoryTokenStore()
        fun start() = FakeChatRepository(backgroundScope, simulateReplies = false, profiles = profiles).also { testScheduler.runCurrent() }

        val first = start()
        assertTrue(first.sessionReady.value)
        assertNull(first.currentUser.value)
        first.signIn("0901234567", "123456")
        first.updateProfile("Lan", "")
        testScheduler.runCurrent()

        val second = start()
        assertEquals("Lan", second.currentUser.value?.name)
        assertEquals("Lan", second.users.value["me"]?.name)
        second.signOut()
        testScheduler.runCurrent()
        assertNull(start().currentUser.value)
    }

    @Test
    fun `rejects a wrong password or an invalid phone`() = runRepo { repo ->
        assertEquals(AuthResult.WrongCredentials, repo.signIn("0901234567", "sai-mat-khau"))
        assertEquals(AuthResult.InvalidPhone, repo.signIn("12345", "123456"))
        assertNull(repo.currentUser.value)
    }

    @Test
    fun `rejects sign-up with an existing phone number`() = runRepo { repo ->
        assertEquals(AuthResult.PhoneTaken, repo.signUp("Ai do", "0901234567", "abcdef"))
        val ok = repo.signUp("Lan", "0911222333", "abcdef")
        assertTrue(ok is AuthResult.Success)
        assertEquals("Lan", repo.currentUser.value?.name)
    }

    @Test
    fun `sending updates messages and the conversation's last message`() = runRepo { repo ->
        repo.signIn("0901234567", "123456")
        val before = repo.messages("c1").first().size
        repo.send("c1", MessageBody.Text("Xin chao"))
        val after = repo.messages("c1").first()
        assertEquals(before + 1, after.size)
        assertEquals(MessageBody.Text("Xin chao"), after.last().body)
        assertEquals(MessageStatus.Sent, after.last().status)
        assertEquals(after.last().id, repo.conversations.value.first { it.id == "c1" }.lastMessage?.id)
    }

    @Test
    fun `finds users by phone number`() = runRepo { repo ->
        repo.signIn("0901234567", "123456")
        assertEquals("u8", repo.findByPhone("+84888999000")?.id)
        assertNull(repo.findByPhone("+84900000000"))
        // Never finds yourself.
        assertNull(repo.findByPhone("+84901234567"))
    }

    @Test
    fun `finds users by username without revealing their number`() = runRepo { repo ->
        repo.signIn("0901234567", "123456")
        assertEquals("u8" to "", repo.searchUsers("octram").single().let { it.id to it.phone })
        assertTrue("Never suggests yourself", repo.searchUsers("hoangduong").isEmpty())
        assertTrue(repo.searchUsers("nobody").isEmpty())
        // Whoever types the number knows it already.
        repo.findByPhone("+84888999000")
        assertEquals("+84888999000", repo.users.value["u8"]?.phone)
    }

    @Test
    fun `usernames are unique and can be changed`() = runRepo { repo ->
        assertEquals(AuthResult.UsernameTaken, repo.signUp("Lan", "0911222333", "abcdef", "lequochuy"))
        assertEquals(AuthResult.InvalidUsername, repo.signUp("Lan", "0911222333", "abcdef", "a b"))
        assertTrue(repo.signUp("Lan", "0911222333", "abcdef", "@Lan_01") is AuthResult.Success)
        assertEquals("lan_01", repo.currentUser.value?.username)
        assertEquals("username_taken", repo.changeUsername("lequochuy"))
        assertEquals("invalid_username", repo.changeUsername("x"))
        assertNull(repo.changeUsername("lan_02"))
        assertEquals("lan_02", repo.users.value["me"]?.username)
    }

    @Test
    fun `opening a direct chat reuses the existing one or creates a new one`() = runRepo { repo ->
        assertEquals("c1", repo.openDirect("u1"))
        repo.acceptFriend("u9")
        val created = repo.openDirect("u9")
        assertNotEquals("c1", created)
        assertEquals(created, repo.openDirect("u9"))
        assertTrue("strangers cannot start a chat", runCatching { repo.openDirect("u8") }.isFailure)
    }

    @Test
    fun `friend requests can be sent, taken back, declined and accepted`() = runRepo { repo ->
        fun requests() = repo.friendRequests.value.map { it.userId to it.incoming }
        assertEquals(listOf("u9" to true), requests())
        repo.requestFriend("u8")
        repo.requestFriend("u8")
        assertEquals(listOf("u8" to false, "u9" to true), requests())
        assertTrue("not ours to accept", runCatching { repo.acceptFriend("u8") }.isFailure)
        repo.removeFriendRequest("u8")
        assertEquals(listOf("u9" to true), requests())
        // Asking someone who already asked us is a yes.
        repo.requestFriend("u9")
        assertEquals(emptyList<Any>(), requests())
        assertTrue("u9" in repo.friendIds.value)
        repo.removeFriend("u9")
        assertFalse("u9" in repo.friendIds.value)
    }

    @Test
    fun `creates a group with me and the selected members`() = runRepo { repo ->
        val id = repo.createGroup("  Nhom test  ", listOf("u1", "u2", "u1"))
        val group = repo.conversations.value.first { it.id == id }
        assertTrue(group.isGroup)
        assertEquals("Nhom test", group.title)
        assertEquals(listOf("me", "u1", "u2"), group.memberIds)
    }

    @Test
    fun `adds members to a group once`() = runRepo { repo ->
        repo.addMembers("c2", listOf("u1", "u7", "u7"))
        assertEquals(listOf("me", "u1", "u3", "u5", "u7"), repo.conversations.value.first { it.id == "c2" }.memberIds)
    }

    @Test
    fun `marks as read and toggles pin`() = runRepo { repo ->
        repo.markRead("c2")
        assertEquals(0, repo.conversations.value.first { it.id == "c2" }.unread)
        val pinned = repo.conversations.value.first { it.id == "c5" }.pinned
        repo.togglePin("c5")
        assertEquals(!pinned, repo.conversations.value.first { it.id == "c5" }.pinned)
    }

    @Test
    fun `profile update keeps the old name when blank`() = runRepo { repo ->
        repo.signIn("0901234567", "123456")
        repo.updateProfile("   ", "Bio moi")
        assertEquals("Hoàng Dương", repo.currentUser.value?.name)
        assertEquals("Bio moi", repo.currentUser.value?.bio)
        assertNotNull(repo.users.value["me"])
    }
}
