package vn.ltdd.nook.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private val JsonType = "application/json".toMediaType()

/** Adds `Authorization: Bearer <access token>` to every API request when signed in. */
class AuthInterceptor(private val tokens: TokenStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val access = tokens.current?.access ?: return chain.proceed(chain.request())
        return chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $access").build())
    }
}

/**
 * On a 401, trades the refresh token for a new pair and retries the request once.
 * If refreshing fails the session is over: tokens are cleared and [onSessionExpired] runs.
 */
class TokenAuthenticator(
    private val baseUrl: String,
    private val tokens: TokenStore,
    private val refreshClient: OkHttpClient,
    private val onSessionExpired: () -> Unit,
) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        // Only requests that carried a token, and never twice in a row.
        val sent = response.request.header("Authorization")?.removePrefix("Bearer ") ?: return null
        if (response.priorResponse != null) return null
        if (response.request.url.encodedPath.endsWith("/auth/refresh")) return null

        val fresh = synchronized(lock) {
            val current = tokens.current ?: return null
            // Another thread already refreshed while this request was in flight.
            if (current.access != sent) current else refresh(current.refresh)
        } ?: return null
        return response.request.newBuilder().header("Authorization", "Bearer ${fresh.access}").build()
    }

    private fun refresh(refreshToken: String): Tokens? {
        val body = ApiJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken)).toRequestBody(JsonType)
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/auth/refresh").post(body).build()
        val result = runCatching {
            refreshClient.newCall(request).execute().use { res ->
                if (res.code == 401 || res.code == 404) return@use null
                if (!res.isSuccessful) throw java.io.IOException("refresh failed: ${res.code}")
                val pair = ApiJson.decodeFromString(TokenPair.serializer(), res.body.string())
                Tokens(pair.accessToken, pair.refreshToken)
            }
        }
        // A network error is not a logout: keep the tokens and let the request fail.
        if (result.isFailure) return null
        val tokensOrNull = result.getOrNull()
        if (tokensOrNull == null) {
            tokens.save(null)
            onSessionExpired()
        } else {
            tokens.save(tokensOrNull)
        }
        return tokensOrNull
    }
}

/** Builds the Retrofit API on top of [base], with token handling. */
fun createApi(baseUrl: String, base: OkHttpClient, tokens: TokenStore, onSessionExpired: () -> Unit): NookApi {
    val client = base.newBuilder()
        .addInterceptor(AuthInterceptor(tokens))
        .authenticator(TokenAuthenticator(baseUrl, tokens, base, onSessionExpired))
        .build()
    return Retrofit.Builder()
        .baseUrl(baseUrl.trimEnd('/') + "/")
        .client(client)
        .addConverterFactory(ApiJson.asConverterFactory(JsonType))
        .build()
        .create(NookApi::class.java)
}

/**
 * The `/ws` connection. Reconnects with backoff while [start]ed; [onOpen] runs after every (re)connect
 * so the repository can catch up on anything it missed while offline.
 */
class RealtimeSocket(
    private val baseUrl: String,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val accessToken: () -> String?,
    /** Called before reconnecting, e.g. a cheap API call so an expired token gets refreshed. */
    private val beforeReconnect: suspend () -> Unit,
    private val onOpen: () -> Unit,
    private val onFrame: (Frame) -> Unit,
) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var wanted = false
    private var retryJob: Job? = null
    private var attempt = 0

    val connected: Boolean get() = socket != null

    fun start() {
        wanted = true
        if (socket == null) connect()
    }

    fun stop() {
        wanted = false
        retryJob?.cancel()
        socket?.close(1000, "bye")
        socket = null
    }

    /** @return false if the socket is not connected (the frame is dropped). */
    fun send(frame: Frame): Boolean = socket?.send(ApiJson.encodeToString(Frame.serializer(), frame)) == true

    private fun connect() {
        val token = accessToken() ?: return
        val http = baseUrl.trimEnd('/') + "/ws"
        val url = http.toHttpUrl().newBuilder().addQueryParameter("token", token).build()
        val request = Request.Builder().url(url).build()
        client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                attempt = 0
                onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { ApiJson.decodeFromString(Frame.serializer(), text) }.onSuccess(onFrame)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        })
    }

    private fun dropped(webSocket: WebSocket) {
        if (socket === webSocket || socket == null) socket = null
        if (!wanted) return
        retryJob?.cancel()
        retryJob = scope.launch {
            delay((1_000L shl attempt.coerceAtMost(4)).coerceAtMost(15_000L))
            attempt++
            runCatching { beforeReconnect() }
            if (wanted && socket == null) connect()
        }
    }
}
