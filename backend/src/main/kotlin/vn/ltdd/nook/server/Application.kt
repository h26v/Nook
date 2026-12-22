package vn.ltdd.nook.server

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.event.Level
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

fun main() {
    val config = AppConfig.fromEnv()
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") { module(config) }.start(wait = true)
}

/**
 * Wires plugins, services and routes. Tests call this with a Testcontainers database.
 * @param db created here by default; tests pass a shared one so they can clean tables between runs.
 * @param closeDb whether stopping the server closes [db] (tests keep their shared pool open).
 * @param callGrace how long someone in a group call may lose the connection (e.g. Wi-Fi to 4G) before they count as gone.
 */
fun Application.module(config: AppConfig, db: Db = Db(config.database), closeDb: Boolean = true, callGrace: Duration = 15.seconds) {
    val hub = Hub()
    val service = ChatService(db, hub::isOnline)
    val realtime = Realtime(service, hub)
    val tokens = Tokens(config.jwtSecret, config.accessTokenTtlMs, config.refreshTokenTtlMs)
    val storage: FileStorage = when (val s = config.storage) {
        is StorageConfig.Local -> LocalFileStorage(s.directory, config.jwtSecret)
        is StorageConfig.S3 -> S3FileStorage(s)
    }
    if (config.seedDemo) runBlocking { DemoSeed(db, service).run() }

    install(XForwardedHeaders)
    install(CallLogging) {
        level = Level.INFO
        filter { it.request.path() != "/health" }
    }
    install(ContentNegotiation) { json(NookJson) }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(HttpStatusCode.fromValue(e.status), ErrorResponse(e.code)) }
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request")) }
    }
    install(Authentication) {
        jwt("jwt") {
            verifier(tokens.accessVerifier)
            validate { credential -> credential.payload.subject?.let { JWTPrincipal(credential.payload) } }
            challenge { _, _ -> call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized")) }
        }
    }

    routing {
        apiRoutes(config, service, tokens, realtime, storage)

        // Browsers and OkHttp cannot set headers on a WebSocket handshake easily, so the token is a query parameter.
        webSocket("/ws") {
            val userId = call.request.queryParameters["token"]?.let(tokens::verifyAccess)
            if (userId == null) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unauthorized"))
                return@webSocket
            }
            if (hub.join(userId, this)) realtime.presenceChanged(userId, true)
            try {
                for (frame in incoming) {
                    if (frame is Frame.Text) realtime.handle(userId, frame.readText(), this)
                }
            } finally {
                if (hub.leave(userId, this)) {
                    realtime.presenceChanged(userId, false)
                    this@module.launch {
                        delay(callGrace)
                        if (!hub.isOnline(userId)) realtime.leaveAllCalls(userId)
                    }
                }
            }
        }
    }

    if (closeDb) monitor.subscribe(io.ktor.server.application.ApplicationStopped) { db.close() }
}
