package vn.ltdd.nook.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.remote.ApiMappers.toDto
import vn.ltdd.nook.data.remote.ApiMappers.toModel

class ApiMappersTest {
    private val base = "http://10.0.2.2:8080"

    @Test
    fun `message bodies decode from the contract JSON`() {
        val json = """
            [{"id":"1","clientId":"a","conversationId":"c","senderId":"u","sentAt":5,"status":"seen","body":{"type":"text","text":"hi"}},
             {"id":"2","clientId":"b","conversationId":"c","senderId":"u","sentAt":6,"status":"sent","body":{"type":"photo","url":"/files/p.jpg","width":800,"height":400,"caption":"x"}},
             {"id":"3","clientId":"c","conversationId":"c","senderId":"u","sentAt":7,"status":"sent","body":{"type":"file","url":"http://h/f.pdf","fileName":"f.pdf","sizeBytes":10}},
             {"id":"4","clientId":"d","conversationId":"c","senderId":"u","sentAt":8,"status":"sent","body":{"type":"voice","url":"http://h/v.m4a","seconds":3}}]
        """.trimIndent()
        val messages = ApiJson.decodeFromString<List<MessageDto>>(json).map { it.toModel(base) }
        assertEquals(MessageBody.Text("hi"), messages[0].body)
        assertEquals(MessageStatus.Seen, messages[0].status)
        val photo = messages[1].body as MessageBody.Photo
        assertEquals("$base/files/p.jpg", photo.url)
        assertEquals(2f, photo.aspect, 0.001f)
        assertEquals("x", photo.caption)
        assertEquals(MessageBody.FileDoc("f.pdf", 10, "http://h/f.pdf"), messages[2].body)
        assertEquals(MessageBody.Voice(3, "http://h/v.m4a"), messages[3].body)
    }

    @Test
    fun `bodies encode with a type discriminator`() {
        val dto = MessageBody.Voice(4, "http://h/v.m4a").toDto()!!
        val json = ApiJson.encodeToString(MessageBodyDto.serializer(), dto)
        assertEquals("""{"type":"voice","url":"http://h/v.m4a","seconds":4}""", json)
    }

    @Test
    fun `placeholder attachments without a url cannot be sent`() {
        assertNull(MessageBody.Photo(hue = 10f).toDto())
        assertNull(MessageBody.FileDoc("a.pdf", 1).toDto())
        assertEquals(MessageBodyDto.Photo("u", 640, 480, ""), MessageBody.Photo(10f, url = "u").toDto(640, 480))
    }

    @Test
    fun `call directions and hues map`() {
        val log = CallLogDto("k", "c", "missed", video = true, at = 1, durationSec = 0).toModel()
        assertEquals(CallDirection.Missed, log.direction)
        assertEquals(CallDirection.Incoming, log.copy().let { CallLogDto("k", "c", "incoming", false, 1, 3).toModel().direction })
        assertEquals(CallDirection.Declined, CallLogDto("k", "c", "declined", false, 1, 0).toModel().direction)
        assertTrue(CallLogDto("k", "c", "outgoing", false, 1, 0, answered = false).toModel().unansweredByOthers)
        // Older servers do not say whether a call was answered.
        assertFalse(ApiJson.decodeFromString<CallLogDto>("""{"id":"k","conversationId":"c","direction":"outgoing","video":false,"at":1,"durationSec":0}""").toModel().unansweredByOthers)
        // Same id, same avatar color on every launch.
        assertEquals(ApiMappers.hueOf("user-1"), ApiMappers.hueOf("user-1"), 0f)
    }
}
