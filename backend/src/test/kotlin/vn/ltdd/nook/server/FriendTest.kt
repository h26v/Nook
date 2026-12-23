package vn.ltdd.nook.server

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Friend requests, and what only friends may do. */
class FriendTest {
    private suspend fun HttpClient.ask(from: Session, to: Session, phone: String? = null) =
        post("/friend-requests") { auth(from); json(FriendRequest(to.user.id, phone)) }

    private suspend fun HttpClient.accept(who: Session, from: Session) = post("/friend-requests/${from.user.id}/accept") { auth(who) }
    private suspend fun HttpClient.requests(who: Session): List<FriendDto> = get("/friend-requests") { auth(who) }.body()
    private suspend fun HttpClient.friends(who: Session): List<String> = get("/contacts") { auth(who) }.body<List<UserDto>>().map { it.name }

    @Test
    fun `a request makes two people friends once it is accepted`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        assertEquals("outgoing", client.ask(a, b).body<FriendDto>().relation)
        // Asking twice is fine and still one request.
        assertEquals("outgoing", client.ask(a, b).body<FriendDto>().relation)
        assertEquals(listOf("B" to "outgoing"), client.requests(a).map { it.user.name to it.relation })
        assertEquals(listOf("A" to "incoming"), client.requests(b).map { it.user.name to it.relation })
        assertEquals(emptyList(), client.friends(a) + client.friends(b))
        // The sender cannot answer for the other person.
        assertEquals("request_not_found", client.accept(a, b).body<ErrorResponse>().error)

        assertEquals("friend", client.accept(b, a).body<FriendDto>().relation)
        assertEquals(listOf("B"), client.friends(a))
        assertEquals(listOf("A"), client.friends(b))
        assertEquals(emptyList(), client.requests(a) + client.requests(b))
        // Accepting twice, or asking a friend again, changes nothing.
        assertEquals(HttpStatusCode.OK, client.accept(b, a).status)
        assertEquals("friend", client.ask(a, b).body<FriendDto>().relation)
    }

    @Test
    fun `asking someone who already asked is a yes`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        client.ask(a, b, phone = "+84888999000")
        assertEquals("friend", client.ask(b, a).body<FriendDto>().relation)
        // Only the one who typed the number keeps seeing it.
        assertEquals("+84888999000", client.get("/contacts") { auth(a) }.body<List<UserDto>>().single().phone)
        assertEquals("", client.get("/contacts") { auth(b) }.body<List<UserDto>>().single().phone)
    }

    @Test
    fun `two people asking each other at the same moment become friends`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        repeat(5) {
            coroutineScope { listOf(async { client.ask(a, b) }, async { client.ask(b, a) }).awaitAll() }
            assertEquals(listOf("B"), client.friends(a))
            assertEquals(listOf("A"), client.friends(b))
            assertEquals(emptyList(), client.requests(a))
            client.delete("/contacts/${b.user.id}") { auth(a) }
        }
    }

    @Test
    fun `a request can be declined or taken back, and sent again`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        for ((who, other) in listOf(b to a, a to b)) {
            client.ask(a, b)
            assertEquals(HttpStatusCode.NoContent, client.delete("/friend-requests/${other.user.id}") { auth(who) }.status)
            assertEquals(emptyList(), client.requests(a) + client.requests(b))
            // Too late to accept.
            assertEquals(HttpStatusCode.NotFound, client.accept(b, a).status)
        }
        // Nothing left to remove.
        assertEquals(HttpStatusCode.NoContent, client.delete("/friend-requests/${b.user.id}") { auth(a) }.status)
        assertEquals("outgoing", client.ask(a, b).body<FriendDto>().relation)
    }

    @Test
    fun `requests to yourself or to nobody are refused`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        assertEquals("cannot_add_self", client.ask(a, a).body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.NotFound, client.post("/friend-requests") { auth(a); json(FriendRequest(UUID.randomUUID().toString())) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/friend-requests").status)
    }

    @Test
    fun `only friends can start a chat or be added to a group`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        val c = client.signUp("C", "0912345678")
        suspend fun direct() = client.post("/conversations/direct") { auth(a); json(DirectRequest(b.user.id)) }
        suspend fun group() = client.post("/conversations/group") { auth(a); json(GroupRequest("Team", listOf(b.user.id, c.user.id))) }

        client.ask(a, b)
        client.befriend(a, c)
        assertEquals("not_friends", direct().body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.Forbidden, group().status)
        client.accept(b, a)
        val chat: ConversationDto = direct().body()
        assertEquals(HttpStatusCode.OK, group().status)

        // The chat outlives the friendship: both can still open it and write in it.
        assertEquals(HttpStatusCode.NoContent, client.delete("/contacts/${a.user.id}") { auth(b) }.status)
        assertEquals(listOf("C"), client.friends(a))
        assertEquals(emptyList(), client.friends(b))
        assertEquals(chat.id, direct().body<ConversationDto>().id)
        assertEquals(HttpStatusCode.OK, client.post("/conversations/${chat.id}/messages") { auth(a); json(SendMessageRequest("m1", MessageBodyDto.Text("hi"))) }.status)
        assertEquals(HttpStatusCode.Forbidden, group().status)
    }

    @Test
    fun `both phones are told about every step`() = apiTest { client ->
        val a = client.signUp("A", "0901234567")
        val b = client.signUp("B", "0888999000")
        client.webSocket("/ws?token=${a.token}") wsA@{
            client.webSocket("/ws?token=${b.token}") {
                suspend fun relations() = listOf(this@wsA, this).map { it.next("friend.updated").data(FriendDto.serializer()) }.let { (forA, forB) ->
                    assertEquals("B" to "A", forA.user.name to forB.user.name)
                    forA.relation to forB.relation
                }
                client.ask(a, b)
                assertEquals("outgoing" to "incoming", relations())
                client.accept(b, a)
                assertEquals("friend" to "friend", relations())
                client.delete("/contacts/${b.user.id}") { auth(a) }
                assertEquals("none" to "none", relations())
                // How older apps add someone.
                assertEquals(HttpStatusCode.NoContent, client.post("/contacts") { auth(b); json(FriendRequest(a.user.id)) }.status)
                assertEquals("incoming" to "outgoing", relations())
                client.delete("/friend-requests/${b.user.id}") { auth(a) }
                assertEquals("none" to "none", relations())
            }
        }
    }

    @Test
    fun `contacts from before friend requests become friends or requests`() {
        val config = TestDb.emptyDatabase("friends_migration_test")
        Flyway.configure().dataSource(config.jdbcUrl, config.user, config.password).target("7").load().migrate()
        val (me, mutual, talked, silent) = List(4) { UUID.randomUUID() }
        DriverManager.getConnection(config.jdbcUrl, config.user, config.password).use { c ->
            c.createStatement().use { sql ->
                listOf(me to "me", mutual to "mutual", talked to "talked", silent to "silent").forEachIndexed { i, (id, name) ->
                    sql.execute("INSERT INTO users (id, name, username, phone, password_hash, created_at) VALUES ('$id', '$name', '$name' || 'user', '+8490000000$i', 'x', 1)")
                }
                listOf(me to mutual, mutual to me, me to talked, me to silent).forEach { (owner, contact) ->
                    sql.execute("INSERT INTO contacts (owner_id, contact_id, created_at, knows_phone) VALUES ('$owner', '$contact', 7, true)")
                }
                for (other in listOf(talked, silent)) {
                    val chat = UUID.randomUUID()
                    val key = listOf(me.toString(), other.toString()).sorted().joinToString(":")
                    sql.execute("INSERT INTO conversations (id, is_group, direct_key, created_by, created_at) VALUES ('$chat', false, '$key', '$me', 1)")
                    for (sender in listOfNotNull(me, talked.takeIf { it == other })) {
                        sql.execute("INSERT INTO messages (client_id, conversation_id, sender_id, sent_at, type, text) VALUES ('$chat', '$chat', '$sender', 5, 'text', 'hi')")
                    }
                }
            }
        }
        Db(config).use { db ->
            runBlocking {
                val service = ChatService(db)
                assertEquals(listOf("mutual", "talked"), service.contacts(me).map { it.name })
                assertEquals(listOf("me"), service.contacts(talked).map { it.name })
                assertEquals(listOf("silent" to "outgoing"), service.friendRequests(me).map { it.user.name to it.relation })
                assertEquals(listOf("me" to "incoming"), service.friendRequests(silent).map { it.user.name to it.relation })
                // What people knew about phone numbers stays the same.
                assertTrue(service.friendRequests(me).single().user.phone.isNotEmpty())
                assertEquals("", service.contacts(talked).single().phone)
            }
        }
    }
}
