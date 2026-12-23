package vn.ltdd.nook.server

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import kotlin.time.Duration.Companion.milliseconds

/** One PostgreSQL container for the whole test run; tables are emptied before each test. */
object TestDb {
    private val container: PostgreSQLContainer by lazy {
        PostgreSQLContainer("postgres:16-alpine").apply { start() }
    }

    val db: Db by lazy { Db(DatabaseConfig(container.jdbcUrl, container.username, container.password)) }

    /** An extra, empty database without any tables, for testing migrations. */
    fun emptyDatabase(name: String): DatabaseConfig {
        container.createConnection("").use { c ->
            c.createStatement().use {
                it.execute("DROP DATABASE IF EXISTS $name WITH (FORCE)")
                it.execute("CREATE DATABASE $name")
            }
        }
        return DatabaseConfig(container.jdbcUrl.replace("/${container.databaseName}", "/$name"), container.username, container.password)
    }

    suspend fun reset() = db.query {
        TransactionManager.current().exec(
            "TRUNCATE hidden_messages, call_participants, call_logs, message_reads, messages, conversation_members, conversations, contacts, users RESTART IDENTITY CASCADE",
        )
    }
}

val uploadDir: String = Files.createTempDirectory("nook-uploads").toString()

fun testConfig() = AppConfig(
    port = 0,
    database = DatabaseConfig("unused", "", ""),
    jwtSecret = "test-secret",
    publicBaseUrl = null,
    storage = StorageConfig.Local(uploadDir),
)

/** Runs [block] against a fresh, empty database with the full application module installed. */
fun apiTest(config: AppConfig = testConfig(), block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) {
    // Start the container (and pull the image on the first run) outside testApplication's 1 minute timeout.
    TestDb.db
    testApplication { runApiTest(config, block) }
}

private suspend fun ApplicationTestBuilder.runApiTest(config: AppConfig, block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) {
    TestDb.reset()
    application { module(config, TestDb.db, closeDb = false, callGrace = 200.milliseconds) }
    val client = createClient {
        install(ContentNegotiation) { json(NookJson) }
        install(WebSockets)
    }
    block(client)
}

fun HttpRequestBuilder.json(body: Any) {
    contentType(ContentType.Application.Json)
    setBody(body)
}

/** A signed-in test user. */
data class Session(val user: UserDto, val token: String, val refreshToken: String)

suspend fun HttpClient.signUp(name: String, phone: String, password: String = "secret1", username: String? = null): Session {
    val res: AuthResponse = post("/auth/signup") { json(SignUpRequest(name, phone, password, username)) }.body()
    return Session(res.user, res.accessToken, res.refreshToken)
}

fun HttpRequestBuilder.auth(session: Session) = bearerAuth(session.token)
