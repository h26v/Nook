package vn.ltdd.nook.server

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Editing a message, recalling it for everyone, and deleting it for oneself. */
class MessageActionsTest {
    private class Chat(val client: HttpClient, val a: Session, val b: Session, val id: String) {
        private var sent = 0
        suspend fun send(by: Session, body: MessageBodyDto = MessageBodyDto.Text("m$sent")): MessageDto =
            client.post("/conversations/$id/messages") { auth(by); json(SendMessageRequest("c${sent++}", body)) }.body()
        suspend fun edit(by: Session, m: MessageDto, text: String): HttpResponse = client.patch("/conversations/$id/messages/${m.id}") { auth(by); json(EditMessageRequest(text)) }
        suspend fun recall(by: Session, m: MessageDto): HttpResponse = client.post("/conversations/$id/messages/${m.id}/recall") { auth(by) }
        suspend fun hide(by: Session, m: MessageDto): HttpResponse = client.delete("/conversations/$id/messages/${m.id}") { auth(by) }
        suspend fun history(by: Session): List<MessageDto> = client.get("/conversations/$id/messages") { auth(by) }.body()
        suspend fun inbox(by: Session): ConversationDto = client.get("/conversations/$id") { auth(by) }.body()
    }

    private suspend fun HttpClient.chat(): Chat {
        val a = signUp("A", "0901234567")
        val b = signUp("B", "0888999000")
        return Chat(this, a, b, post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body<ConversationDto>().id)
    }

    private val MessageDto.text get() = (body as MessageBodyDto.Text).text

    @Test
    fun `the sender can edit a text and the other person sees it change`() = apiTest { client ->
        val chat = client.chat()
        val message = chat.send(chat.a)
        assertNull(message.editedAt)
        client.webSocket("/ws?token=${chat.b.token}") {
            assertEquals("fixed", chat.edit(chat.a, message, " fixed ").body<MessageDto>().text)
            val event = next("message.updated").data(MessageDto.serializer())
            assertEquals(message.id to "fixed", event.id to event.text)
        }
        val seen = chat.history(chat.b).single()
        assertEquals("fixed" to message.sentAt, seen.text to seen.sentAt)
        assertNotNull(seen.editedAt)
        assertEquals("fixed", chat.inbox(chat.b).lastMessage?.text)

        assertEquals("not_sender", chat.edit(chat.b, message, "mine now").body<ErrorResponse>().error)
        assertEquals("invalid_text", chat.edit(chat.a, message, "  ").body<ErrorResponse>().error)
        assertEquals("not_editable", chat.edit(chat.a, chat.send(chat.a, MessageBodyDto.Voice("http://x/v.m4a", 3)), "x").body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.NotFound, chat.edit(client.signUp("C", "0977001122"), message, "x").status)
    }

    @Test
    fun `recalling erases the content for everyone`() = apiTest { client ->
        val chat = client.chat()
        val message = chat.send(chat.a, MessageBodyDto.Photo("http://x/p.jpg", 10, 10, "secret"))
        client.webSocket("/ws?token=${chat.b.token}") {
            chat.recall(chat.a, message)
            assertTrue(next("message.updated").data(MessageDto.serializer()).recalled)
        }
        for (who in listOf(chat.a, chat.b)) {
            val left = chat.history(who).single()
            assertEquals(true to "", left.recalled to left.text)
            assertEquals(true, chat.inbox(who).lastMessage?.recalled)
        }
        assertEquals("message_recalled", chat.edit(chat.a, message, "back").body<ErrorResponse>().error)
        assertEquals("message_recalled", chat.recall(chat.a, message).body<ErrorResponse>().error)
        assertEquals("not_sender", chat.recall(chat.a, chat.send(chat.b)).body<ErrorResponse>().error)
    }

    @Test
    fun `recalling deletes the sender's own file and never someone else's`() = apiTest { client ->
        val chat = client.chat()
        suspend fun upload(by: Session): String {
            val target: UploadResponse = client.post("/uploads") { auth(by); json(UploadRequest("p.jpg", "image/jpeg", 3)) }.body()
            assertEquals(HttpStatusCode.OK, client.put(target.uploadUrl) { setBody(byteArrayOf(1, 2, 3)) }.status)
            return target.fileUrl
        }
        val mine = upload(chat.a)
        val theirs = upload(chat.b)
        for (url in listOf(mine, theirs)) assertEquals(HttpStatusCode.OK, chat.recall(chat.a, chat.send(chat.a, MessageBodyDto.Photo(url, 1, 1))).status)
        assertEquals(HttpStatusCode.NotFound, client.get(mine).status)
        assertEquals(HttpStatusCode.OK, client.get(theirs).status)

        val owner = UUID.randomUUID()
        val key = objectKey(owner, "a.jpg")
        assertEquals(key, ownedKey(owner, "https://files.example/bucket/$key"))
        assertNull(ownedKey(UUID.randomUUID(), "https://files.example/bucket/$key"))
        assertNull(ownedKey(owner, "https://files.example/$key/../../../x"))
    }

    @Test
    fun `deleting for yourself leaves the message for the other person`() = apiTest { client ->
        val chat = client.chat()
        val first = chat.send(chat.a)
        val second = chat.send(chat.a)
        client.webSocket("/ws?token=${chat.b.token}") {
            // Anyone's message can be hidden. B's other phones hear about it.
            assertEquals(HttpStatusCode.NoContent, chat.hide(chat.b, second).status)
            assertEquals(second.id, next("message.hidden").data(MessageHiddenEvent.serializer()).messageId)
        }
        assertEquals(listOf(first.id), chat.history(chat.b).map { it.id })
        assertEquals(first.id to 1, chat.inbox(chat.b).let { it.lastMessage?.id to it.unread })
        assertEquals(listOf(first.id, second.id), chat.history(chat.a).map { it.id })
        assertEquals(HttpStatusCode.NoContent, chat.hide(chat.b, second).status)
        assertEquals(HttpStatusCode.NotFound, chat.hide(client.signUp("C", "0977001122"), first).status)
    }
}
