package vn.ltdd.nook.server

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.Frame as WsFrame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer

/** Skips frames until one of [type] arrives. */
suspend fun DefaultClientWebSocketSession.next(type: String, timeoutMs: Long = 5_000): Frame = withTimeout(timeoutMs) {
    while (true) {
        val frame = incoming.receive() as? WsFrame.Text ?: continue
        val parsed = NookJson.decodeFromString(Frame.serializer(), frame.readText())
        if (parsed.type == type) return@withTimeout parsed
    }
    @Suppress("UNREACHABLE_CODE")
    error("unreachable")
}

fun <T> Frame.data(serializer: KSerializer<T>): T = NookJson.decodeFromJsonElement(serializer, data)

suspend fun <T> DefaultClientWebSocketSession.emit(type: String, serializer: KSerializer<T>, data: T) {
    send(WsFrame.Text(NookJson.encodeToString(Frame.serializer(), Frame(type, NookJson.encodeToJsonElement(serializer, data)))))
}
