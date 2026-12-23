package vn.ltdd.nook.server

import java.net.URI

/** Where uploaded files are stored. */
sealed interface StorageConfig {
    /** Files are kept on the server's disk and served from `/files/{key}`. Good for demos and tests. */
    data class Local(val directory: String) : StorageConfig

    /** Files go to an S3-compatible bucket (MinIO locally). */
    data class S3(
        val endpoint: String,
        /** Endpoint the phone can reach. Differs from [endpoint] when the server talks to MinIO over a Docker network. */
        val publicEndpoint: String,
        val accessKey: String,
        val secretKey: String,
        val bucket: String,
        val region: String,
    ) : StorageConfig
}

data class DatabaseConfig(val jdbcUrl: String, val user: String, val password: String)

data class AppConfig(
    val port: Int,
    val database: DatabaseConfig,
    val jwtSecret: String,
    /**
     * Base URL used to build file URLs, e.g. https://nook-demo.onrender.com.
     * When null, it is taken from each request, so the emulator (10.0.2.2) and a phone on Wi-Fi both work.
     */
    val publicBaseUrl: String?,
    val storage: StorageConfig,
    val accessTokenTtlMs: Long = 60 * 60_000L,
    val refreshTokenTtlMs: Long = 30L * 24 * 60 * 60_000L,
    val maxUploadBytes: Long = 25L * 1024 * 1024,
    /** Creates demo accounts and conversations on start (idempotent). */
    val seedDemo: Boolean = false,
    /** STUN servers handed to call clients. */
    val stunUrls: List<String> = listOf(DEFAULT_STUN),
    /** TURN relay for calls between phones behind NAT; null when not configured. */
    val turn: TurnConfig? = null,
    /** Folder with the Android app that `GET /app/latest` offers as an update. */
    val releaseDir: String = "releases",
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig {
            val port = env["PORT"]?.toIntOrNull() ?: 8080
            val storage = when (env["STORAGE"]?.lowercase() ?: "local") {
                "s3" -> StorageConfig.S3(
                    endpoint = env["S3_ENDPOINT"] ?: "http://localhost:9000",
                    publicEndpoint = env["S3_PUBLIC_ENDPOINT"] ?: env["S3_ENDPOINT"] ?: "http://localhost:9000",
                    accessKey = env["S3_ACCESS_KEY"] ?: "nook",
                    secretKey = env["S3_SECRET_KEY"] ?: "nook-secret",
                    bucket = env["S3_BUCKET"] ?: "nook",
                    region = env["S3_REGION"] ?: "us-east-1",
                )
                else -> StorageConfig.Local(env["UPLOAD_DIR"] ?: "uploads")
            }
            return AppConfig(
                port = port,
                database = databaseFromEnv(env),
                jwtSecret = env["JWT_SECRET"] ?: "dev-only-secret-change-me",
                publicBaseUrl = env["PUBLIC_BASE_URL"]?.trimEnd('/'),
                storage = storage,
                seedDemo = env["SEED_DEMO"]?.toBooleanStrictOrNull() ?: false,
                stunUrls = env["STUN_URLS"]?.let(::splitList) ?: listOf(DEFAULT_STUN),
                turn = turnFromEnv(env),
                releaseDir = env["RELEASE_DIR"] ?: "releases",
            )
        }

        const val DEFAULT_STUN = "stun:stun.l.google.com:19302"

        /** TURN is on when both TURN_URLS (comma separated) and TURN_SECRET are set. */
        internal fun turnFromEnv(env: Map<String, String>): TurnConfig? {
            val urls = env["TURN_URLS"]?.let(::splitList).orEmpty()
            val secret = env["TURN_SECRET"]?.takeIf { it.isNotBlank() } ?: return null
            if (urls.isEmpty()) return null
            val ttl = env["TURN_TTL_SECONDS"]?.toLongOrNull() ?: TurnConfig(urls, secret).ttlSeconds
            return TurnConfig(urls, secret, ttl)
        }

        private fun splitList(value: String): List<String> = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        /**
         * Accepts either JDBC settings or a `postgres://user:pass@host:port/db` URL,
         * which is what hosting services such as Render and Railway provide.
         */
        internal fun databaseFromEnv(env: Map<String, String>): DatabaseConfig {
            val url = env["DATABASE_URL"] ?: "jdbc:postgresql://localhost:5432/nook"
            if (url.startsWith("jdbc:")) {
                return DatabaseConfig(url, env["DATABASE_USER"] ?: "nook", env["DATABASE_PASSWORD"] ?: "nook")
            }
            val uri = URI(url)
            val (user, password) = (uri.userInfo ?: ":").split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val port = if (uri.port == -1) 5432 else uri.port
            val query = uri.query?.let { "?$it" } ?: ""
            return DatabaseConfig("jdbc:postgresql://${uri.host}:$port${uri.path}$query", user, password)
        }
    }
}
