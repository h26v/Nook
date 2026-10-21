package vn.ltdd.nook.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import java.util.Date
import java.util.UUID

object Passwords {
    private const val COST = 10

    fun hash(password: String): String = BCrypt.withDefaults().hashToString(COST, password.toCharArray())

    fun verify(password: String, hash: String): Boolean = BCrypt.verifyer().verify(password.toCharArray(), hash).verified
}

/**
 * Issues and verifies JWTs. Access tokens authorize API calls; refresh tokens only work on `/auth/refresh`.
 * The `typ` claim keeps the two from being swapped.
 */
class Tokens(secret: String, private val accessTtlMs: Long, private val refreshTtlMs: Long, private val now: () -> Long = System::currentTimeMillis) {
    private val algorithm = Algorithm.HMAC256(secret)

    val accessVerifier: JWTVerifier = verifier(ACCESS)
    private val refreshVerifier: JWTVerifier = verifier(REFRESH)

    private fun verifier(type: String) = JWT.require(algorithm).withIssuer(ISSUER).withClaim("typ", type).build()

    fun issue(userId: UUID): Pair<String, String> = sign(userId, ACCESS, accessTtlMs) to sign(userId, REFRESH, refreshTtlMs)

    private fun sign(userId: UUID, type: String, ttl: Long): String = JWT.create()
        .withIssuer(ISSUER)
        .withSubject(userId.toString())
        .withClaim("typ", type)
        // A random id keeps two tokens issued in the same millisecond distinct.
        .withJWTId(UUID.randomUUID().toString())
        .withIssuedAt(Date(now()))
        .withExpiresAt(Date(now() + ttl))
        .sign(algorithm)

    /** @return the user id, or null if the token is invalid, expired or not an access token. */
    fun verifyAccess(token: String): UUID? = runCatching { UUID.fromString(accessVerifier.verify(token).subject) }.getOrNull()

    fun verifyRefresh(token: String): UUID? = runCatching { UUID.fromString(refreshVerifier.verify(token).subject) }.getOrNull()

    companion object {
        const val ISSUER = "nook"
        private const val ACCESS = "access"
        private const val REFRESH = "refresh"
    }
}
