package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsernameTest {

    @Test
    fun `usernames are normalized and checked`() {
        assertEquals("minh_anh", Usernames.normalize(" @Minh_Anh "))
        assertNull(Usernames.normalize("ab"))
        assertNull(Usernames.normalize("1abc"))
        assertNull(Usernames.normalize("minh anh"))
        assertNull(Usernames.normalize("a".repeat(21)))
        assertEquals("dangkhanhlinh", Usernames.baseFor("Đặng Khánh Linh"))
        assertEquals("user", Usernames.baseFor("李"))
    }

    @Test
    fun `search terms accept what people type while looking for a username`() {
        assertEquals("tram", Usernames.searchTerm(" @Trâm "))
        assertEquals("dangkhanh", Usernames.searchTerm("Đặng Khánh"))
        assertEquals("_a1", Usernames.searchTerm("_a1"))
        assertNull(Usernames.searchTerm("t"))
        assertNull(Usernames.searchTerm("@"))
        assertNull(Usernames.searchTerm("a%"))
        assertNull(Usernames.searchTerm("a".repeat(21)))
    }

    @Test
    fun `part of a username suggests matching people, best match first`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567", username = "tram_me")
        listOf("hongoctram", "tramanh", "tram", "ngoc_anh", "ngocxanh").forEachIndexed { i, name -> client.signUp("U$i", "088899900$i", username = name) }
        suspend fun search(q: String) = client.get("/users/search") { auth(me); parameter("q", q) }.body<List<UserDto>>()

        // The exact name, then names that start with it, then the rest. Never yourself.
        assertEquals(listOf("tram", "tramanh", "hongoctram"), search("@Trâm").map { it.username })
        assertTrue(search("tram").all { it.phone.isEmpty() })
        // "_" is an ordinary character here, not a wildcard.
        assertEquals(listOf("ngoc_anh"), search("c_a").map { it.username })
        assertEquals(emptyList(), search("t"))
        assertEquals(emptyList(), search("%%"))
        assertEquals(emptyList(), search("nobody"))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/users/search") { parameter("q", "tram") }.status)
        assertEquals(HttpStatusCode.OK, client.get("/users/search") { auth(me) }.status)
    }

    @Test
    fun `suggestions are limited and show a number that is already known`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567", username = "duong")
        val people = (0..11).map { client.signUp("U$it", "08889990" + "$it".padStart(2, '0'), username = "lan" + ('a' + it)) }
        client.post("/contacts") { auth(me); json(AddContactRequest(people[0].user.id, phone = "+84888999000")) }
        val found: List<UserDto> = client.get("/users/search") { auth(me); parameter("q", "lan") }.body()
        assertEquals(10, found.size)
        assertEquals(listOf("+84888999000", ""), found.take(2).map { it.phone })
    }

    @Test
    fun `sign up takes a chosen username or makes one from the name`() = apiTest { client ->
        assertEquals("tram_ho", client.signUp("Tram", "0888999000", username = "@Tram_Ho").user.username)
        // Older apps do not send a username.
        assertEquals("nguyenminhanh", client.signUp("Nguyễn Minh Anh", "0912345678").user.username)
        assertEquals("nguyenminhanh2", client.signUp("Nguyễn Minh Anh", "0912345679").user.username)

        val taken = client.post("/auth/signup") { json(SignUpRequest("X", "0977001122", "secret1", "TRAM_HO")) }
        assertEquals(HttpStatusCode.Conflict, taken.status)
        assertEquals("username_taken", taken.body<ErrorResponse>().error)
        val invalid = client.post("/auth/signup") { json(SignUpRequest("X", "0977001122", "secret1", "a b")) }
        assertEquals("invalid_username", invalid.body<ErrorResponse>().error)
    }

    @Test
    fun `two people can add each other by username`() = apiTest { client ->
        val a = client.signUp("A", "0901234567", username = "duong")
        val b = client.signUp("B", "0888999000", username = "tram")
        for ((from, to) in listOf(a to b, b to a)) {
            val found: UserDto = client.get("/users/lookup") { auth(from); parameter("username", "@" + to.user.username.uppercase()) }.body()
            assertEquals(to.user.id, found.id)
            client.post("/contacts") { auth(from); json(AddContactRequest(found.id)) }
            assertEquals(listOf(to.user.id), client.get("/contacts") { auth(from) }.body<List<UserDto>>().map { it.id })
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/users/lookup") { auth(a); parameter("username", "nobody") }.status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/users/lookup") { auth(a); parameter("username", "?") }.status)
    }

    @Test
    fun `a phone number is only visible to people who found the account by it`() = apiTest { client ->
        val a = client.signUp("A", "0901234567", username = "duong")
        val b = client.signUp("B", "0888999000", username = "tram")
        suspend fun phoneInContacts() = client.get("/contacts") { auth(a) }.body<List<UserDto>>().single().phone
        assertEquals("", client.get("/users/lookup") { auth(a); parameter("username", "tram") }.body<UserDto>().phone)
        client.post("/contacts") { auth(a); json(AddContactRequest(b.user.id)) }
        client.post("/contacts") { auth(a); json(AddContactRequest(b.user.id, phone = "+84888000000")) }
        assertEquals("", phoneInContacts())
        assertEquals("", client.get("/users/known") { auth(a) }.body<List<UserDto>>().first { it.id == b.user.id }.phone)

        val found: UserDto = client.get("/users/lookup") { auth(a); parameter("phone", "0888999000") }.body()
        client.post("/conversations/direct") { auth(a); json(DirectRequest(found.id, found.phone)) }
        assertEquals("+84888999000", phoneInContacts())
    }

    @Test
    fun `the username can be changed but not to someone else's`() = apiTest { client ->
        val a = client.signUp("A", "0901234567", username = "duong")
        client.signUp("B", "0888999000", username = "tram")
        val taken = client.patch("/me") { auth(a); json(UpdateProfileRequest(username = "tram")) }
        assertEquals(HttpStatusCode.Conflict, taken.status)
        // Saving the profile without changing the username is fine.
        assertEquals("duong", client.patch("/me") { auth(a); json(UpdateProfileRequest(bio = "x", username = "duong")) }.body<UserDto>().username)
        assertEquals("hoang", client.patch("/me") { auth(a); json(UpdateProfileRequest(username = "hoang")) }.body<UserDto>().username)
    }

    @Test
    fun `accounts from before usernames get one and keep their data`() {
        val config = TestDb.emptyDatabase("migration_test")
        Flyway.configure().dataSource(config.jdbcUrl, config.user, config.password).target("2").load().migrate()
        val names = listOf("Nguyễn Minh Anh", "Nguyễn Minh Ánh", "Đặng Khánh Linh", "Lý", "李", "123", "Trần Thị Hồng Nhung Dài", "user")
        val ids = names.map { UUID.randomUUID() }
        val conversation = UUID.randomUUID()
        DriverManager.getConnection(config.jdbcUrl, config.user, config.password).use { c ->
            c.prepareStatement("INSERT INTO users (id, name, phone, password_hash, created_at) VALUES (?, ?, ?, 'x', ?)").use { insert ->
                names.forEachIndexed { i, name ->
                    insert.setObject(1, ids[i])
                    insert.setString(2, name)
                    insert.setString(3, "+8490000000$i")
                    insert.setLong(4, i.toLong())
                    insert.executeUpdate()
                }
            }
            c.createStatement().use {
                it.execute("INSERT INTO conversations (id, is_group, title, created_by, created_at) VALUES ('$conversation', true, 'Old', '${ids[0]}', 1)")
                it.execute("INSERT INTO conversation_members (conversation_id, user_id, joined_at) VALUES ('$conversation', '${ids[0]}', 1), ('$conversation', '${ids[1]}', 1)")
                it.execute("INSERT INTO messages (client_id, conversation_id, sender_id, sent_at, type, text) VALUES ('m', '$conversation', '${ids[0]}', 5, 'text', 'hi')")
                it.execute("INSERT INTO call_logs (id, conversation_id, caller_id, video, started_at, answered_at, ended_at) VALUES ('old', '$conversation', '${ids[0]}', true, 10, 1000, 4000)")
            }
        }

        // Opening the database runs the remaining migrations.
        Db(config).use { db ->
            runBlocking {
                val service = ChatService(db)
                assertEquals(
                    listOf("nguyenminhanh", "nguyenminhanh2", "dangkhanhlinh", "userly", "user", "user2", "tranthihongnhu", "user3"),
                    ids.map { service.user(it).username },
                )
                assertEquals(names, ids.map { service.user(it).name })
                assertEquals("Old", service.conversations(ids[1]).single().title)
                assertEquals(1, service.conversations(ids[1]).single().unread)
                // Group calls from before participants were recorded keep their old meaning.
                assertEquals("incoming" to 3, service.callLogs(ids[1]).single().let { it.direction to it.durationSec })
                assertEquals(1, db.query { Messages.selectAll().count() })
            }
        }
    }
}
