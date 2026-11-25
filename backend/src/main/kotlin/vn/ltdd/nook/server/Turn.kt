package vn.ltdd.nook.server

import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A TURN server (coturn) using the shared-secret REST scheme (`use-auth-secret`): the server never stores
 * TURN passwords, it signs short-lived ones that coturn checks with the same secret.
 */
data class TurnConfig(val urls: List<String>, val secret: String, val ttlSeconds: Long = 24 * 60 * 60)

/** Builds the ICE servers a client uses for a call: STUN always, TURN when configured. */
object IceServers {
    fun forUser(stunUrls: List<String>, turn: TurnConfig?, userId: UUID, nowSeconds: Long = System.currentTimeMillis() / 1000): IceServersResponse {
        val servers = mutableListOf<IceServerDto>()
        if (stunUrls.isNotEmpty()) servers += IceServerDto(stunUrls)
        if (turn != null && turn.urls.isNotEmpty()) {
            // coturn reads the expiry from the part before the colon.
            val username = "${nowSeconds + turn.ttlSeconds}:$userId"
            servers += IceServerDto(turn.urls, username, credential(turn.secret, username))
        }
        return IceServersResponse(servers)
    }

    /** base64(HMAC-SHA1(secret, username)), as coturn expects. */
    fun credential(secret: String, username: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(username.toByteArray()))
    }
}
