package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatRoutesTest {

    @Test
    fun `lookup finds a user by phone number in any format`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        client.signUp("Tram", "0888999000")
        val found = client.get("/users/lookup") { auth(me); parameter("phone", "0888 999 000") }
        assertEquals("Tram", found.body<UserDto>().name)
        val missing = client.get("/users/lookup") { auth(me); parameter("phone", "0977000000") }
        assertEquals(HttpStatusCode.NotFound, missing.status)
        val invalid = client.get("/users/lookup") { auth(me); parameter("phone", "12") }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
    }

    @Test
    fun `contacts can be added and listed`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        assertEquals(HttpStatusCode.NoContent, client.post("/contacts") { auth(me); json(AddContactRequest(other.user.id)) }.status)
        // Adding twice is fine.
        assertEquals(HttpStatusCode.NoContent, client.post("/contacts") { auth(me); json(AddContactRequest(other.user.id)) }.status)
        assertEquals(listOf("Tram"), client.get("/contacts") { auth(me) }.body<List<UserDto>>().map { it.name })
        assertEquals(HttpStatusCode.BadRequest, client.post("/contacts") { auth(me); json(AddContactRequest(me.user.id)) }.status)
    }

    @Test
    fun `opening a direct chat is idempotent`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val a: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()
        val b: ConversationDto = client.post("/conversations/direct") { auth(other); json(DirectRequest(me.user.id)) }.body()
        assertEquals(a.id, b.id)
        assertEquals(false, a.isGroup)
        assertEquals(setOf(me.user.id, other.user.id), a.memberIds.toSet())
        // Starting a chat saves the other person as a contact.
        assertEquals(listOf(other.user.id), client.get("/contacts") { auth(me) }.body<List<UserDto>>().map { it.id })
    }

    @Test
    fun `a group needs a title and at least two other members`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val a = client.signUp("A", "0912345678")
        val b = client.signUp("B", "0987654321")
        val tooSmall = client.post("/conversations/group") { auth(me); json(GroupRequest("Team", listOf(a.user.id))) }
        assertEquals("too_few_members", tooSmall.body<ErrorResponse>().error)
        val noTitle = client.post("/conversations/group") { auth(me); json(GroupRequest(" ", listOf(a.user.id, b.user.id))) }
        assertEquals("invalid_title", noTitle.body<ErrorResponse>().error)
        val group: ConversationDto = client.post("/conversations/group") { auth(me); json(GroupRequest("Team", listOf(a.user.id, b.user.id))) }.body()
        assertTrue(group.isGroup)
        assertEquals(3, group.memberIds.size)
        assertEquals(listOf("Team"), client.get("/conversations") { auth(b) }.body<List<ConversationDto>>().map { it.title })
    }

    @Test
    fun `messages are stored, paged and deduplicated by clientId`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()

        val sent = (1..5).map { i ->
            client.post("/conversations/${conv.id}/messages") { auth(me); json(SendMessageRequest("c$i", MessageBodyDto.Text("hi $i"))) }.body<MessageDto>()
        }
        val retry: MessageDto = client.post("/conversations/${conv.id}/messages") { auth(me); json(SendMessageRequest("c5", MessageBodyDto.Text("hi 5"))) }.body()
        assertEquals(sent.last().id, retry.id)

        val all: List<MessageDto> = client.get("/conversations/${conv.id}/messages") { auth(other) }.body()
        assertEquals((1..5).map { "hi $it" }, all.map { (it.body as MessageBodyDto.Text).text })

        val page: List<MessageDto> = client.get("/conversations/${conv.id}/messages") { auth(other); parameter("limit", 2) }.body()
        assertEquals(listOf("c4", "c5"), page.map { it.clientId })
    }

    @Test
    fun `attachments keep their metadata`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()
        val bodies = listOf(
            MessageBodyDto.Photo("http://x/files/a.jpg", 800, 600, "Sketch"),
            MessageBodyDto.File("http://x/files/report.pdf", "report.pdf", 294_600),
            MessageBodyDto.Voice("http://x/files/v.m4a", 14),
        )
        bodies.forEachIndexed { i, body -> client.post("/conversations/${conv.id}/messages") { auth(me); json(SendMessageRequest("a$i", body)) } }
        val stored: List<MessageDto> = client.get("/conversations/${conv.id}/messages") { auth(other) }.body()
        assertEquals(bodies, stored.map { it.body })
    }

    @Test
    fun `unread counts drop and messages become seen after reading`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()
        repeat(3) { i -> client.post("/conversations/${conv.id}/messages") { auth(me); json(SendMessageRequest("m$i", MessageBodyDto.Text("x"))) } }

        val before = client.get("/conversations") { auth(other) }.body<List<ConversationDto>>().single()
        assertEquals(3, before.unread)
        assertEquals("sent", before.lastMessage?.status)
        assertEquals(0, client.get("/conversations") { auth(me) }.body<List<ConversationDto>>().single().unread)

        val lastId = before.lastMessage!!.id
        assertEquals(HttpStatusCode.NoContent, client.post("/conversations/${conv.id}/read") { auth(other); json(ReadRequest(lastId)) }.status)
        val after = client.get("/conversations") { auth(other) }.body<List<ConversationDto>>().single()
        assertEquals(0, after.unread)
        assertEquals("seen", client.get("/conversations") { auth(me) }.body<List<ConversationDto>>().single().lastMessage?.status)
    }

    @Test
    fun `non-members cannot read or write a conversation`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val stranger = client.signUp("Stranger", "0977001122")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()
        assertEquals(HttpStatusCode.NotFound, client.get("/conversations/${conv.id}/messages") { auth(stranger) }.status)
        val write = client.post("/conversations/${conv.id}/messages") { auth(stranger); json(SendMessageRequest("x", MessageBodyDto.Text("hi"))) }
        assertEquals(HttpStatusCode.NotFound, write.status)
    }

    @Test
    fun `pinning is per member`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }.body()
        client.post("/conversations/${conv.id}/pin") { auth(me); json(PinRequest(true)) }
        assertTrue(client.get("/conversations") { auth(me) }.body<List<ConversationDto>>().single().pinned)
        assertEquals(false, client.get("/conversations") { auth(other) }.body<List<ConversationDto>>().single().pinned)
    }

    @Test
    fun `conversations carry their creation time`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()
        assertTrue(conv.createdAt > 0)
    }

    @Test
    fun `empty conversations have no last message`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val other = client.signUp("Tram", "0888999000")
        client.post("/conversations/direct") { auth(me); json(DirectRequest(other.user.id)) }
        assertNull(client.get("/conversations") { auth(me) }.body<List<ConversationDto>>().single().lastMessage)
    }
}
