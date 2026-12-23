package vn.ltdd.nook.server

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.Frame as WsFrame
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adding members to a group, and group calls. */
class GroupTest {
    private class Team(val a: Session, val b: Session, val c: Session, val group: ConversationDto)

    private suspend fun HttpClient.team(): Team {
        val a = signUp("A", "0901234567")
        val b = signUp("B", "0912345678")
        val c = signUp("C", "0987654321")
        befriend(a, b, c)
        befriend(b, c)
        return Team(a, b, c, post("/conversations/group") { auth(a); json(GroupRequest("Team", listOf(b.user.id, c.user.id))) }.body())
    }

    private suspend fun DefaultClientWebSocketSession.join(callId: String, group: ConversationDto, video: Boolean = true, rejoin: Boolean = false) =
        emit("call.join", CallJoinEvent.serializer(), CallJoinEvent(callId, group.id, video, rejoin))

    private suspend fun DefaultClientWebSocketSession.participants() = next("call.participants").data(CallParticipantsEvent.serializer())

    /** Opens a socket for each session, nested, so all stay connected while [block] runs. */
    private suspend fun HttpClient.connected(vararg sessions: Session, block: suspend (List<DefaultClientWebSocketSession>) -> Unit) {
        suspend fun open(i: Int, open: List<DefaultClientWebSocketSession>) {
            if (i == sessions.size) return block(open)
            webSocket("/ws?token=${sessions[i].token}") {
                // Seeing the newcomer come online proves its socket is registered.
                open.firstOrNull()?.next("presence")
                open(i + 1, open + this)
            }
        }
        open(0, emptyList())
    }

    private suspend fun HttpClient.calls(s: Session): List<CallLogDto> = get("/calls") { auth(s) }.body()

    @Test
    fun `any member can add people to a group`() = apiTest { client ->
        val team = client.team()
        val d = client.signUp("D", "0977001122")
        client.befriend(team.b, d)
        client.post("/conversations/${team.group.id}/messages") { auth(team.a); json(SendMessageRequest("m1", MessageBodyDto.Text("before"))) }
        delay(5)

        client.webSocket("/ws?token=${d.token}") {
            // B did not create the group. Adding someone who is already in it changes nothing.
            val updated: ConversationDto = client.post("/conversations/${team.group.id}/members") { auth(team.b); json(AddMembersRequest(listOf(d.user.id, team.c.user.id))) }.body()
            assertEquals(listOf(team.a, team.b, team.c, d).map { it.user.id }.toSet(), updated.memberIds.toSet())
            assertEquals(4, updated.memberIds.size)
            // The new member's app learns about the group at once.
            assertEquals(team.group.id, next("conversation.updated").data(ConversationDto.serializer()).id)
        }
        // They can read the history, but old messages are not unread and are not marked as seen by joining.
        val seenByD = client.get("/conversations") { auth(d) }.body<List<ConversationDto>>().single()
        assertEquals(0, seenByD.unread)
        assertEquals("sent", seenByD.lastMessage?.status)
        assertEquals(1, client.get("/conversations/${team.group.id}/messages") { auth(d) }.body<List<MessageDto>>().size)
        client.post("/conversations/${team.group.id}/messages") { auth(team.a); json(SendMessageRequest("m2", MessageBodyDto.Text("after"))) }
        assertEquals(1, client.get("/conversations") { auth(d) }.body<List<ConversationDto>>().single().unread)
    }

    @Test
    fun `adding members is refused for outsiders, direct chats and unknown users`() = apiTest { client ->
        val team = client.team()
        val d = client.signUp("D", "0977001122")
        suspend fun add(conv: String, by: Session, who: String) = client.post("/conversations/$conv/members") { auth(by); json(AddMembersRequest(listOf(who))) }
        assertEquals(HttpStatusCode.NotFound, add(team.group.id, d, d.user.id).status)
        assertEquals("member_not_found", add(team.group.id, team.a, UUID.randomUUID().toString()).body<ErrorResponse>().error)
        assertEquals("not_friends", add(team.group.id, team.a, d.user.id).body<ErrorResponse>().error)
        val direct: ConversationDto = client.directChat(team.a, team.b)
        assertEquals("not_a_group", add(direct.id, team.a, d.user.id).body<ErrorResponse>().error)
    }

    @Test
    fun `any member can rename a group and change its photo`() = apiTest { client ->
        val team = client.team()
        suspend fun update(by: Session, req: UpdateGroupRequest) = client.patch("/conversations/${team.group.id}") { auth(by); json(req) }
        assertEquals(team.a.user.id, team.group.ownerId)

        client.webSocket("/ws?token=${team.c.token}") {
            // B does not own the group.
            assertEquals("New name", update(team.b, UpdateGroupRequest(title = "  New name ")).body<ConversationDto>().title)
            assertEquals("New name", next("conversation.updated").data(ConversationDto.serializer()).title)
            update(team.b, UpdateGroupRequest(avatarUrl = "http://x/photo.jpg"))
            val event = next("conversation.updated").data(ConversationDto.serializer())
            assertEquals("New name" to "http://x/photo.jpg", event.title to event.avatarUrl)
        }
        assertNull(update(team.a, UpdateGroupRequest(avatarUrl = "")).body<ConversationDto>().avatarUrl)

        assertEquals("invalid_title", update(team.a, UpdateGroupRequest(title = " ")).body<ErrorResponse>().error)
        assertEquals("invalid_title", update(team.a, UpdateGroupRequest(title = "x".repeat(49))).body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.NotFound, update(client.signUp("D", "0977001122"), UpdateGroupRequest(title = "Mine")).status)
        val direct: ConversationDto = client.directChat(team.a, team.b)
        assertEquals("not_a_group", client.patch("/conversations/${direct.id}") { auth(team.a); json(UpdateGroupRequest(title = "x")) }.body<ErrorResponse>().error)
        assertNull(direct.ownerId)
    }

    @Test
    fun `only the owner can remove others, and everyone hears about it`() = apiTest { client ->
        val team = client.team()
        suspend fun remove(by: Session, who: Session) = client.delete("/conversations/${team.group.id}/members/${who.user.id}") { auth(by) }
        client.post("/conversations/${team.group.id}/messages") { auth(team.c); json(SendMessageRequest("m1", MessageBodyDto.Text("hi"))) }
        assertEquals("not_owner", remove(team.b, team.c).body<ErrorResponse>().error)

        client.connected(team.b, team.c) { (wsB, wsC) ->
            assertEquals(HttpStatusCode.NoContent, remove(team.a, team.c).status)
            assertEquals(team.group.id, wsC.next("conversation.removed").data(ConversationRemovedEvent.serializer()).conversationId)
            assertEquals(listOf(team.a, team.b).map { it.user.id }, wsB.next("conversation.updated").data(ConversationDto.serializer()).memberIds)
        }
        assertEquals(emptyList(), client.get("/conversations") { auth(team.c) }.body<List<ConversationDto>>())
        assertEquals(HttpStatusCode.NotFound, client.get("/conversations/${team.group.id}/messages") { auth(team.c) }.status)
        // Their messages stay, and so does the name to show with them.
        assertEquals(1, client.get("/conversations/${team.group.id}/messages") { auth(team.b) }.body<List<MessageDto>>().size)
        assertTrue(client.get("/users/known") { auth(team.b) }.body<List<UserDto>>().any { it.id == team.c.user.id })
        // Removing someone who is already gone is not an error.
        assertEquals(HttpStatusCode.NoContent, remove(team.a, team.c).status)
        // They can be added back.
        client.post("/conversations/${team.group.id}/members") { auth(team.b); json(AddMembersRequest(listOf(team.c.user.id))) }
        assertEquals(1, client.get("/conversations") { auth(team.c) }.body<List<ConversationDto>>().size)
    }

    @Test
    fun `when the owner leaves, the member who has been there longest takes over`() = apiTest { client ->
        val team = client.team()
        val d = client.signUp("D", "0977001122")
        client.befriend(team.a, d)
        suspend fun leave(who: Session) = client.delete("/conversations/${team.group.id}/members/${who.user.id}") { auth(who) }.status
        suspend fun group(by: Session) = client.get("/conversations/${team.group.id}") { auth(by) }.body<ConversationDto>()
        delay(5)
        client.post("/conversations/${team.group.id}/members") { auth(team.a); json(AddMembersRequest(listOf(d.user.id))) }

        assertEquals(HttpStatusCode.NoContent, leave(team.b))
        assertEquals(team.a.user.id, group(d).ownerId)
        assertEquals(HttpStatusCode.NoContent, leave(team.a))
        assertEquals(team.c.user.id, group(d).ownerId)
        assertEquals(HttpStatusCode.NotFound, leave(team.a))
        assertEquals(HttpStatusCode.NoContent, leave(team.c))
        assertEquals(d.user.id, group(d).ownerId)
        // The last one out.
        assertEquals(HttpStatusCode.NoContent, leave(d))
        val direct: ConversationDto = client.directChat(team.a, team.b)
        assertEquals("not_a_group", client.delete("/conversations/${direct.id}/members/${team.a.user.id}") { auth(team.a) }.body<ErrorResponse>().error)
    }

    @Test
    fun `someone removed during a group call is taken out of it`() = apiTest { client ->
        val team = client.team()
        client.connected(team.a, team.b, team.c) { (wsA, wsB, wsC) ->
            wsA.join("k1", team.group)
            wsA.participants()
            wsB.next("call.ring")
            wsC.next("call.ring")
            wsB.join("k1", team.group)
            wsB.participants()
            for ((who, ws) in listOf(team.b to wsB, team.c to wsC)) {
                client.delete("/conversations/${team.group.id}/members/${who.user.id}") { auth(team.a) }
                // B was talking, C's phone was still ringing: both stop.
                assertEquals("removed", ws.next("call.end").data(CallEndEvent.serializer()).reason)
            }
            assertEquals(team.b.user.id, wsA.next("call.left").data(CallMemberEvent.serializer()).userId)
        }
    }

    @Test
    fun `a group call rings everyone and connects each pair`() = apiTest { client ->
        val team = client.team()
        val (a, b, c) = listOf(team.a, team.b, team.c)
        client.connected(a, b, c) { (wsA, wsB, wsC) ->
            wsA.join("k1", team.group)
            assertEquals(emptyList(), wsA.participants().userIds)
            assertEquals(CallRingEvent("k1", team.group.id, true, a.user.id), wsB.next("call.ring").data(CallRingEvent.serializer()))
            wsC.next("call.ring")

            wsB.join("k1", team.group)
            assertEquals(listOf(a.user.id), wsB.participants().userIds)
            assertEquals(b.user.id, wsA.next("call.joined").data(CallMemberEvent.serializer()).userId)

            // B offers to A only. C is not in the call yet, so nothing can be sent to C.
            wsB.emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("k1", team.group.id, true, "for-c", toUserId = c.user.id))
            wsB.emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("k1", team.group.id, true, "for-a", toUserId = a.user.id))
            val offer = wsA.next("call.offer").data(CallOfferEvent.serializer())
            assertEquals("for-a" to b.user.id, offer.sdp to offer.fromUserId)
            wsA.emit("call.answer", CallOfferEvent.serializer(), CallOfferEvent("k1", team.group.id, true, "answer", toUserId = b.user.id))
            assertEquals("answer", wsB.next("call.answer").data(CallOfferEvent.serializer()).sdp)
            wsA.emit("call.ice", CallIceEvent.serializer(), CallIceEvent("k1", IceCandidateDto("0", 0, "candidate"), toUserId = b.user.id))
            assertEquals(a.user.id, wsB.next("call.ice").data(CallIceEvent.serializer()).fromUserId)

            // C pressed "call" instead of answering: same call, not a second one.
            wsC.join("k2", team.group)
            val present = wsC.participants()
            assertEquals("k1" to "k2", present.callId to present.requestId)
            assertEquals(listOf(a.user.id, b.user.id), present.userIds)

            wsA.emit("call.leave", CallMemberEvent.serializer(), CallMemberEvent("k1"))
            assertEquals(a.user.id, wsC.next("call.left").data(CallMemberEvent.serializer()).userId)
            // One member cannot end it for the others.
            wsA.emit("call.end", CallEndEvent.serializer(), CallEndEvent("k1", "hangup"))
            wsB.emit("call.leave", CallMemberEvent.serializer(), CallMemberEvent("k1"))
            wsC.next("call.left")
            wsC.emit("call.leave", CallMemberEvent.serializer(), CallMemberEvent("k1"))
            assertEquals("hangup", wsA.next("call.end").data(CallEndEvent.serializer()).reason)
        }
        assertEquals(listOf("outgoing", "incoming", "incoming"), listOf(a, b, c).map { client.calls(it).single().direction })
    }

    @Test
    fun `joining from a second phone tells the first one but not the phone that joined`() = apiTest { client ->
        val team = client.team()
        client.connected(team.a, team.b) { (wsA, phone) ->
            client.webSocket("/ws?token=${team.b.token}") {
                val tablet = this
                // Seeing this arrive proves the second socket is registered.
                tablet.emit("typing", TypingEvent.serializer(), TypingEvent(team.group.id))
                wsA.next("typing")

                wsA.join("k1", team.group)
                phone.next("call.ring")
                phone.join("k1", team.group)
                phone.participants()
                assertEquals(team.b.user.id, tablet.next("call.joined").data(CallMemberEvent.serializer()).userId)

                tablet.join("k1", team.group)
                assertEquals(listOf(team.a.user.id), tablet.participants().userIds)
                // The phone did not hear of its own join, so this one is the tablet's.
                assertEquals(team.b.user.id, phone.next("call.joined").data(CallMemberEvent.serializer()).userId)
                repeat(2) { assertEquals(team.b.user.id, wsA.next("call.joined").data(CallMemberEvent.serializer()).userId) }

                phone.emit("typing", TypingEvent.serializer(), TypingEvent(team.group.id))
                wsA.next("typing")
                assertNull(generateSequence { phone.incoming.tryReceive().getOrNull() as? WsFrame.Text }.firstOrNull { "call.joined" in it.readText() })
            }
        }
    }

    @Test
    fun `the history tells declined and missed group calls apart`() = apiTest { client ->
        val team = client.team()
        client.connected(team.a, team.b) { (wsA, wsB) ->
            wsA.join("k1", team.group, video = false)
            wsB.next("call.ring")
            wsB.emit("call.decline", CallMemberEvent.serializer(), CallMemberEvent("k1"))
            assertEquals("declined", wsB.next("call.end").data(CallEndEvent.serializer()).reason)
            // C is offline and has not declined, so A keeps ringing until they give up.
            wsA.emit("call.leave", CallMemberEvent.serializer(), CallMemberEvent("k1"))
            assertEquals("cancelled", wsA.next("call.end").data(CallEndEvent.serializer()).reason)
            // The call is over: nobody can walk back into it.
            wsB.join("k1", team.group)
            assertEquals("ended", wsB.next("call.end").let { if (it.data(CallEndEvent.serializer()).reason == "cancelled") wsB.next("call.end") else it }.data(CallEndEvent.serializer()).reason)
        }
        assertEquals(listOf("outgoing", "declined", "missed"), listOf(team.a, team.b, team.c).map { client.calls(it).single().direction })
        // Someone added later does not see calls from before they joined.
        delay(5)
        val d = client.signUp("D", "0977001122")
        client.befriend(team.a, d)
        client.post("/conversations/${team.group.id}/members") { auth(team.a); json(AddMembersRequest(listOf(d.user.id))) }
        assertEquals(emptyList(), client.calls(d))
    }

    @Test
    fun `losing the connection leaves the call after a grace period`() = apiTest { client ->
        val team = client.team()
        client.connected(team.a) { (wsA) ->
            wsA.join("k1", team.group)
            client.webSocket("/ws?token=${team.b.token}") {
                join("k1", team.group)
                participants()
            }
            assertEquals(team.b.user.id, wsA.next("call.left").data(CallMemberEvent.serializer()).userId)
        }
    }

    @Test
    fun `outsiders and direct chats cannot use group calls`() = apiTest { client ->
        val team = client.team()
        val d = client.signUp("D", "0977001122")
        val direct: ConversationDto = client.directChat(d, team.a)
        client.webSocket("/ws?token=${d.token}") {
            join("k1", team.group)
            join("k2", direct)
            // A frame that does get an answer proves the two before it were handled.
            emit("call.offer", CallOfferEvent.serializer(), CallOfferEvent("k3", direct.id, video = false, sdp = "s"))
            emit("call.end", CallEndEvent.serializer(), CallEndEvent("k3", "cancelled"))
        }
        // "k2" (a group call in a direct chat) was never recorded.
        assertTrue(client.calls(team.a).none { it.id == "k1" || it.id == "k2" })
    }

    @Test
    fun `a call has a maximum size and ends when everyone declines`() = runBlocking {
        val conv = UUID.randomUUID()
        val people = List(3) { UUID.randomUUID() }
        val calls = GroupCalls(maxParticipants = 2)
        assertTrue(assertIs<GroupCalls.JoinResult.Joined>(calls.join("k", conv, people[0], true)).created)
        calls.join("k", conv, people[1], true)
        assertIs<GroupCalls.JoinResult.Full>(calls.join("k", conv, people[2], true))
        // Joining again (after a reconnect) lists the others and does not count twice.
        assertEquals(listOf(people[1]), assertIs<GroupCalls.JoinResult.Joined>(calls.join("k", conv, people[0], true)).others)
        assertNull(calls.leave("k", people[2]))
        assertEquals(listOf(people[1]), calls.leave("k", people[0])!!.remaining)
        assertTrue(calls.leave("k", people[1])!!.ended)

        // Everyone declining ends the call for the lone caller.
        calls.join("k2", conv, people[0], true)
        assertEquals(false, calls.decline("k2", people[1], people)!!.ended)
        assertTrue(calls.decline("k2", people[2], people)!!.ended)
    }
}
