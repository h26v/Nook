package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UploadAndConfigTest {

    /** The test client talks to the in-process server, so absolute URLs are reduced to path + query. */
    private fun local(url: String): String = Url(url).let { it.encodedPathAndQuery }

    @Test
    fun `a presigned upload can be written once and read back`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val target: UploadResponse = client.post("/uploads") { auth(me); json(UploadRequest("bản phác thảo.jpg", "image/jpeg", 4)) }.body()
        assertTrue(target.fileUrl.endsWith(".jpg"))

        val bytes = byteArrayOf(1, 2, 3, 4)
        assertEquals(HttpStatusCode.OK, client.put(local(target.uploadUrl)) { setBody(bytes) }.status)
        val read = client.get(local(target.fileUrl))
        assertContentEquals(bytes, read.bodyAsBytes())
        assertEquals("nosniff", read.headers["X-Content-Type-Options"])
        assertNull(read.headers["Content-Disposition"], "photos are shown inline")
    }

    @Test
    fun `other uploads are served as downloads`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val target: UploadResponse = client.post("/uploads") { auth(me); json(UploadRequest("page.html", "text/html", 4)) }.body()
        client.put(local(target.uploadUrl)) { setBody("<b>".toByteArray()) }
        assertEquals("attachment", client.get(local(target.fileUrl)).headers["Content-Disposition"])
    }

    @Test
    fun `uploads need a valid signature`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val target: UploadResponse = client.post("/uploads") { auth(me); json(UploadRequest("a.txt", "text/plain", 4)) }.body()
        val tampered = local(target.uploadUrl).replace(Regex("sig=[^&]+"), "sig=forged")
        assertEquals(HttpStatusCode.Forbidden, client.put(tampered) { setBody(byteArrayOf(1)) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/uploads") { json(UploadRequest("a.txt", "text/plain", 4)) }.status)
    }

    @Test
    fun `oversized uploads are refused up front`() = apiTest { client ->
        val me = client.signUp("Me", "0901234567")
        val res = client.post("/uploads") { auth(me); json(UploadRequest("big.zip", "application/zip", 100L * 1024 * 1024)) }
        assertEquals(HttpStatusCode.PayloadTooLarge, res.status)
    }

    @Test
    fun `object keys are sanitized`() {
        val owner = UUID.randomUUID()
        val key = objectKey(owner, "../../etc/pass wd.txt")
        assertTrue(key.startsWith("u/$owner/"))
        assertTrue(key.endsWith("/pass_wd.txt"))
        assertNull(LocalFileStorage(uploadDir, "s").fileFor("../outside.txt"))
    }

    @Test
    fun `hosting style DATABASE_URL is converted to JDBC`() {
        val db = AppConfig.databaseFromEnv(mapOf("DATABASE_URL" to "postgres://nook:pw@db.example.com/nook_prod?sslmode=require"))
        assertEquals(DatabaseConfig("jdbc:postgresql://db.example.com:5432/nook_prod?sslmode=require", "nook", "pw"), db)
        val jdbc = AppConfig.databaseFromEnv(mapOf("DATABASE_URL" to "jdbc:postgresql://localhost:5433/x", "DATABASE_USER" to "u", "DATABASE_PASSWORD" to "p"))
        assertEquals(DatabaseConfig("jdbc:postgresql://localhost:5433/x", "u", "p"), jdbc)
    }

    @Test
    fun `phone numbers normalize like the Android app`() {
        assertEquals("+84901234567", PhoneNumbers.normalizeVn("0901 234 567"))
        assertEquals("+84901234567", PhoneNumbers.normalizeVn("090.123.4567"))
        assertEquals("+84901234567", PhoneNumbers.normalizeVn("+84 901234567"))
        assertEquals("+84901234567", PhoneNumbers.normalizeVn("84901234567"))
        assertEquals("+84901234567", PhoneNumbers.normalizeVn("0084901234567"))
        assertNull(PhoneNumbers.normalizeVn("0212345678"))
        assertNull(PhoneNumbers.normalizeVn("090123"))
        assertNull(PhoneNumbers.normalizeVn(""))
    }

    @Test
    fun `demo seed runs once`() = apiTest { client ->
        val service = ChatService(TestDb.db)
        DemoSeed(TestDb.db, service).run()
        DemoSeed(TestDb.db, service).run()
        val res = client.post("/auth/signin") { json(SignInRequest("0901 234 567", DemoSeed.PASSWORD)) }
        assertEquals(HttpStatusCode.OK, res.status)
        val me = res.body<AuthResponse>()
        val convs: List<ConversationDto> = client.get("/conversations") { bearerAuth(me.accessToken) }.body()
        assertEquals(4, convs.size)
        val requests: List<FriendDto> = client.get("/friend-requests") { bearerAuth(me.accessToken) }.body()
        assertEquals(listOf("incoming"), requests.map { it.relation })
        assertEquals(5, client.get("/contacts") { bearerAuth(me.accessToken) }.body<List<UserDto>>().size)
    }
}
