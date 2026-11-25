package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IceServersTest {

    @Test
    fun `credential matches coturn's HMAC-SHA1 scheme`() {
        // Reference value: base64(hmac_sha1("turn-secret", "1700086400:alice")).
        assertEquals("5iY+IeUUagohcNcZFo30lkvz3YM=", IceServers.credential("turn-secret", "1700086400:alice"))
    }

    @Test
    fun `turn credentials expire after the ttl`() {
        val user = UUID.randomUUID()
        val turn = TurnConfig(listOf("turn:203.0.113.5:3478?transport=udp"), "s3cret", ttlSeconds = 600)
        val res = IceServers.forUser(listOf("stun:stun.example.com:3478"), turn, user, nowSeconds = 1_000)

        assertEquals(listOf("stun:stun.example.com:3478"), res.iceServers[0].urls)
        assertNull(res.iceServers[0].username)
        val relay = res.iceServers[1]
        assertEquals("1600:$user", relay.username)
        assertEquals(IceServers.credential("s3cret", "1600:$user"), relay.credential)
    }

    @Test
    fun `turn needs both urls and secret`() {
        assertNull(AppConfig.turnFromEnv(mapOf("TURN_SECRET" to "x")))
        assertNull(AppConfig.turnFromEnv(mapOf("TURN_URLS" to "turn:a:3478")))
        val turn = AppConfig.turnFromEnv(mapOf("TURN_URLS" to "turn:a:3478?transport=udp, turn:a:3478?transport=tcp", "TURN_SECRET" to "x"))
        assertEquals(listOf("turn:a:3478?transport=udp", "turn:a:3478?transport=tcp"), turn?.urls)
    }

    @Test
    fun `endpoint needs a session`() = apiTest { client ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/calls/ice-servers").status)
    }

    @Test
    fun `endpoint returns stun only without turn`() = apiTest { client ->
        val me = client.signUp("An", "0901000001")
        val res: IceServersResponse = client.get("/calls/ice-servers") { auth(me) }.body()
        assertEquals(listOf(listOf(AppConfig.DEFAULT_STUN)), res.iceServers.map { it.urls })
    }

    @Test
    fun `endpoint signs turn credentials for the caller`() = apiTest(
        testConfig().copy(turn = TurnConfig(listOf("turn:203.0.113.5:3478?transport=udp"), "s3cret")),
    ) { client ->
        val me = client.signUp("An", "0901000001")
        val res: IceServersResponse = client.get("/calls/ice-servers") { auth(me) }.body()
        val relay = res.iceServers.single { it.username != null }
        assertTrue(relay.username!!.endsWith(":${me.user.id}"))
        assertEquals(IceServers.credential("s3cret", relay.username!!), relay.credential)
    }
}
