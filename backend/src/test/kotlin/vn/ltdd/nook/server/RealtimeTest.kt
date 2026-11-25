package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.websocket.Frame as WsFrame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RealtimeTest {

    private suspend fun DefaultClientWebSocketSession.next(type: String): Frame = withTimeout(5_000) {
        while (true) {
            val frame = incoming.receive() as? WsFrame.Text ?: continue
            val parsed = NookJson.decodeFromString(Frame.serializer(), frame.readText())
            if (parsed.type == type) return@withTimeout parsed
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    private fun <T> Frame.data(serializer: KSerializer<T>): T = NookJson.decodeFromJsonElement(serializer, data)

    private suspend fun <T> DefaultClientWebSocketSession.emit(type: String, serializer: KSerializer<T>, data: T) {
        send(WsFrame.Text(NookJson.encodeToString(Frame.serializer(), Frame(type, NookJson.encodeToJsonElement(serializer, data)))))
    }

    @Test
    fun `new messages are pushed to members over the socket`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()

        client.webSocket("/ws?token=${a.token}") {
            val wsA = this
            client.webSocket("/ws?token=${b.token}") {
                // A seeing B come online proves B's socket is registered before the message is sent.
                wsA.next("presence")
                val sent: MessageDto = client.post("/conversations/${conv.id}/messages") { auth(a); json(SendMessageRequest("c1", MessageBodyDto.Text("hello"))) }.body()
                val pushed = next("message.new").data(MessageDto.serializer())
                assertEquals(sent.id, pushed.id)
                assertEquals(MessageBodyDto.Text("hello"), pushed.body)
                // The sender's own devices get it too, so a second phone stays in sync.
                assertEquals(sent.id, wsA.next("message.new").data(MessageDto.serializer()).id)
            }
        }
    }

    @Test
    fun `typing and read receipts reach the other member`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()
        val msg: MessageDto = client.post("/conversations/${conv.id}/messages") { auth(a); json(SendMessageRequest("c1", MessageBodyDto.Text("hello"))) }.body()

        client.webSocket("/ws?token=${a.token}") {
            val wsA = this
            client.webSocket("/ws?token=${b.token}") {
                assertEquals(PresenceEvent(b.user.id, true), wsA.next("presence").data(PresenceEvent.serializer()))

                emit("typing", TypingEvent.serializer(), TypingEvent(conv.id))
                assertEquals(TypingEvent(conv.id, b.user.id), wsA.next("typing").data(TypingEvent.serializer()))

                emit("read", ReadEvent.serializer(), ReadEvent(conv.id, msg.id))
                assertEquals(StatusEvent(msg.id, conv.id, "seen"), wsA.next("message.status").data(StatusEvent.serializer()))
            }
            assertEquals(PresenceEvent(b.user.id, false), next("presence").data(PresenceEvent.serializer()))
        }
    }

    @Test
    fun `call signaling is relayed and recorded in the call history`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()

        client.webSocket("/ws?token=${a.token}") {
            val wsA = this
            client.webSocket("/ws?token=${b.token}") {
                val wsB = this
                wsA.next("presence")

                wsA.emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("call1", conv.id, video = true, sdp = "offer-sdp"))
                val offer = wsB.next("call.offer").data(CallOfferEvent.serializer())
                assertEquals("offer-sdp", offer.sdp)
                assertEquals(a.user.id, offer.fromUserId)

                wsB.emit("call.answer", CallOfferEvent.serializer(), CallOfferEvent("call1", conv.id, video = true, sdp = "answer-sdp"))
                assertEquals("answer-sdp", wsA.next("call.answer").data(CallOfferEvent.serializer()).sdp)

                val ice = IceCandidateDto("0", 0, "candidate:1 1 udp 2122260223 10.0.2.15 40000 typ host")
                wsB.emit("call.ice", CallIceEvent.serializer(), CallIceEvent("call1", ice))
                assertEquals(ice, wsA.next("call.ice").data(CallIceEvent.serializer()).candidate)

                wsA.emit("call.end", CallEndEvent.serializer(), CallEndEvent("call1", "hangup"))
                assertEquals("hangup", wsB.next("call.end").data(CallEndEvent.serializer()).reason)
            }
        }

        val callsA: List<CallLogDto> = client.get("/calls") { auth(a) }.body()
        val callsB: List<CallLogDto> = client.get("/calls") { auth(b) }.body()
        assertEquals("outgoing", callsA.single().direction)
        assertEquals("incoming", callsB.single().direction)
        assertTrue(callsB.single().video)
    }

    @Test
    fun `an unanswered call is missed for the callee`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()

        client.webSocket("/ws?token=${a.token}") {
            val wsA = this
            client.webSocket("/ws?token=${b.token}") {
                wsA.next("presence")
                wsA.emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("call2", conv.id, video = false, sdp = "s"))
                next("call.offer")
                wsA.emit("call.end", CallEndEvent.serializer(), CallEndEvent("call2", "cancelled"))
                next("call.end")
            }
        }
        val callsB: List<CallLogDto> = client.get("/calls") { auth(b) }.body()
        assertEquals("missed", callsB.single().direction)
        assertEquals(0, callsB.single().durationSec)
    }

    @Test
    fun `a call the callee declines is not shown as missed`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()

        client.webSocket("/ws?token=${a.token}") {
            val wsA = this
            client.webSocket("/ws?token=${b.token}") {
                wsA.next("presence")
                wsA.emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("call4", conv.id, video = false, sdp = "s"))
                next("call.offer")
                emit("call.end", CallEndEvent.serializer(), CallEndEvent("call4", "declined"))
                wsA.next("call.end")
            }
        }
        val callsA: List<CallLogDto> = client.get("/calls") { auth(a) }.body()
        val callsB: List<CallLogDto> = client.get("/calls") { auth(b) }.body()
        assertEquals("outgoing", callsA.single().direction)
        assertEquals("declined", callsB.single().direction)
    }

    @Test
    fun `strangers cannot start a call in someone else's conversation`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val stranger = client.signUp("S", "0977001122")
        val conv: ConversationDto = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }.body()
        client.webSocket("/ws?token=${stranger.token}") {
            emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("call3", conv.id, video = false, sdp = "s"))
        }
        assertEquals(emptyList(), client.get("/calls") { auth(a) }.body<List<CallLogDto>>())
    }
}
