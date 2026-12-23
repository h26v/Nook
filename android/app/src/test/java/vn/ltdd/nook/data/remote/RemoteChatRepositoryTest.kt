package vn.ltdd.nook.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.ltdd.nook.data.Attachment
import vn.ltdd.nook.data.AuthResult
import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.FriendNews
import vn.ltdd.nook.data.FriendRequest
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.User
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs [RemoteChatRepository] against a MockWebServer that speaks the API contract.
 * The WebSocket is off unless a test is about it; pushed events are fed straight into [RemoteChatRepository.handle].
 */
class RemoteChatRepositoryTest {
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val routes = mutableMapOf<String, (RecordedRequest) -> MockResponse>()
    private lateinit var scope: CoroutineScope

    private val me = UserDto("me", "Me", "+84901234567")
    private val cachedMe = User("me", "Cached name", "+84901234567", hue = 1f)
    private val tram = UserDto("u8", "Tram", "+84888999000")

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()
    private fun <T> json(serializer: kotlinx.serialization.KSerializer<T>, value: T, code: Int = 200) = json(ApiJson.encodeToString(serializer, value), code)
    private fun noContent() = MockResponse.Builder().code(204).build()

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        routes["POST /auth/signin"] = { json(AuthResponse.serializer(), AuthResponse("access1", "refresh1", me)) }
        routes["GET /users/known"] = { json("[]") }
        routes["GET /contacts"] = { json("[]") }
        routes["GET /friend-requests"] = { json("[]") }
        routes["GET /conversations"] = { json("[]") }
        routes["GET /calls"] = { json("[]") }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val key = "${request.method} ${request.url.encodedPath}"
                return routes[key]?.invoke(request) ?: json("""{"error":"not_found"}""", 404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun repo(tokens: TokenStore = MemoryTokenStore(), socket: Boolean = false, newClientId: () -> String = { "client-1" }) = RemoteChatRepository(
        baseUrl = server.url("/").toString(),
        tokens = tokens,
        scope = scope,
        base = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build(),
        newClientId = newClientId,
        useSocket = socket,
    )

    private suspend fun eventually(check: () -> Boolean) = withTimeout(5_000) {
        while (!check()) delay(20)
    }

    private fun frame(type: String, data: String) = Frame(type, ApiJson.decodeFromString(JsonElement.serializer(), data))

    @Test
    fun `signing in stores the tokens and loads the home screen data`() = runBlocking {
        val conv = ConversationDto("c1", isGroup = false, memberIds = listOf("me", "u8"), unread = 2)
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(conv))) }
        routes["GET /contacts"] = { json(ApiJson.encodeToString(listOf(tram))) }
        val tokens = MemoryTokenStore()
        val repo = repo(tokens)

        val result = repo.signIn("0901 234 567", "123456")

        assertTrue(result is AuthResult.Success)
        assertEquals(Tokens("access1", "refresh1"), tokens.current)
        assertEquals("me", repo.currentUser.value?.id)
        assertEquals(listOf("c1"), repo.conversations.value.map { it.id })
        assertEquals(setOf("u8"), repo.friendIds.value)
        assertEquals("Tram", repo.users.value["u8"]?.name)
        // The phone number is sent normalized.
        val signIn = requests.first { it.url.encodedPath == "/auth/signin" }
        assertTrue(signIn.body!!.utf8().contains("+84901234567"))
        // Later requests carry the access token.
        assertEquals("Bearer access1", requests.first { it.url.encodedPath == "/conversations" }.headers["Authorization"])
    }

    @Test
    fun `server errors map to auth results`() = runBlocking {
        val repo = repo()
        routes["POST /auth/signin"] = { json("""{"error":"wrong_credentials"}""", 401) }
        assertEquals(AuthResult.WrongCredentials, repo.signIn("0901234567", "nope12"))
        routes["POST /auth/signup"] = { json("""{"error":"phone_taken"}""", 409) }
        assertEquals(AuthResult.PhoneTaken, repo.signUp("A", "0901234567", "123456"))
        assertEquals(AuthResult.InvalidPhone, repo.signIn("12", "123456"))
        assertNull(repo.currentUser.value)
    }

    @Test
    fun `an unreachable server is a network error`() = runBlocking {
        server.close()
        assertEquals(AuthResult.NetworkError, repo().signIn("0901234567", "123456"))
    }

    @Test
    fun `an expired access token is refreshed and the request retried`() = runBlocking {
        val tokens = MemoryTokenStore(Tokens("old", "refresh1"))
        routes["GET /me"] = { req ->
            if (req.headers["Authorization"] == "Bearer new") json(UserDto.serializer(), me) else json("""{"error":"unauthorized"}""", 401)
        }
        routes["POST /auth/refresh"] = { json(TokenPair.serializer(), TokenPair("new", "refresh2")) }

        // Saved tokens make the repository restore the session on start.
        val repo = repo(tokens)
        eventually { repo.currentUser.value != null }

        assertEquals(Tokens("new", "refresh2"), tokens.current)
        assertEquals(1, requests.count { it.url.encodedPath == "/auth/refresh" })
    }

    @Test
    fun `a rejected refresh token signs the user out`() = runBlocking {
        val tokens = MemoryTokenStore(Tokens("old", "bad"))
        routes["GET /me"] = { json("""{"error":"unauthorized"}""", 401) }
        routes["POST /auth/refresh"] = { json("""{"error":"invalid_refresh_token"}""", 401) }
        val repo = repo(tokens)
        eventually { tokens.current == null }
        assertNull(repo.currentUser.value)
    }

    @Test
    fun `a cached profile signs the user in before the server answers`() = runBlocking {
        val tokens = MemoryTokenStore(Tokens("access1", "refresh1")).apply { saveProfile(cachedMe) }
        val answer = CountDownLatch(1)
        routes["GET /me"] = {
            answer.await(5, TimeUnit.SECONDS)
            json(UserDto.serializer(), me.copy(name = "New name"))
        }
        val repo = repo(tokens)
        eventually { repo.sessionReady.value }
        assertEquals("Cached name", repo.currentUser.value?.name)

        answer.countDown()
        eventually { repo.currentUser.value?.name == "New name" }
        eventually { runBlocking { tokens.loadProfile() }?.name == "New name" }
    }

    @Test
    fun `an unreachable server at launch does not sign the user out`() = runBlocking {
        server.close()
        val tokens = MemoryTokenStore(Tokens("access1", "refresh1")).apply { saveProfile(cachedMe) }
        val repo = repo(tokens)
        eventually { repo.sessionReady.value }
        delay(300)
        assertEquals("Cached name", repo.currentUser.value?.name)
        assertEquals(Tokens("access1", "refresh1"), tokens.current)
        assertFalse("The inbox has not loaded", repo.synced.value)
    }

    @Test
    fun `a failing token refresh at launch does not sign the user out`() = runBlocking {
        routes["GET /me"] = { json("""{"error":"unauthorized"}""", 401) }
        routes["POST /auth/refresh"] = { json("""{"error":"boom"}""", 500) }
        val tokens = MemoryTokenStore(Tokens("old", "refresh1")).apply { saveProfile(cachedMe) }
        val repo = repo(tokens)
        eventually { requests.any { it.url.encodedPath == "/auth/refresh" } }
        delay(200)
        assertEquals("Cached name", repo.currentUser.value?.name)
        assertEquals("refresh1", tokens.current?.refresh)
    }

    @Test
    fun `a session the server refuses ends after the cached profile was shown`() = runBlocking {
        routes["GET /me"] = { json("""{"error":"unauthorized"}""", 401) }
        routes["POST /auth/refresh"] = { json("""{"error":"invalid_refresh_token"}""", 401) }
        val tokens = MemoryTokenStore(Tokens("old", "bad")).apply { saveProfile(cachedMe) }
        val repo = repo(tokens)
        eventually { repo.sessionReady.value && repo.currentUser.value == null }
        assertNull(tokens.loadProfile())
    }

    @Test
    fun `a session saved without a profile waits for the server`() = runBlocking {
        val answer = CountDownLatch(1)
        routes["GET /me"] = {
            answer.await(5, TimeUnit.SECONDS)
            json(UserDto.serializer(), me)
        }
        val tokens = MemoryTokenStore(Tokens("access1", "refresh1"))
        val repo = repo(tokens)
        delay(200)
        assertFalse(repo.sessionReady.value)
        answer.countDown()
        eventually { repo.sessionReady.value }
        assertEquals("me", repo.currentUser.value?.id)
        assertEquals("me", tokens.loadProfile()?.id)
    }

    @Test
    fun `signing out forgets the cached profile`() = runBlocking {
        val tokens = MemoryTokenStore()
        val repo = repo(tokens)
        repo.signIn("0901234567", "123456")
        assertEquals("me", tokens.loadProfile()?.id)
        assertTrue(repo.synced.value)
        repo.signOut()
        eventually { repo.currentUser.value == null && tokens.current == null }
        assertNull(tokens.loadProfile())
        assertFalse(repo.synced.value)
    }

    @Test
    fun `sending shows the message at once and swaps in the server copy`() = runBlocking {
        val conv = ConversationDto("c1", isGroup = false, memberIds = listOf("me", "u8"))
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(conv))) }
        routes["GET /conversations/c1/messages"] = { json("[]") }
        routes["POST /conversations/c1/messages"] = {
            Thread.sleep(200)
            json(MessageDto.serializer(), MessageDto("42", "client-1", "c1", "me", 1000, "sent", MessageBodyDto.Text("hello")))
        }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val sending = scope.async { repo.send("c1", MessageBody.Text("hello")) }

        eventually { repo.messages("c1").let { runBlocking { it.first() } }.any { it.status == MessageStatus.Sending } }
        sending.await()
        val messages = repo.messages("c1").first()
        assertEquals(listOf("42"), messages.map { it.id })
        assertEquals(MessageStatus.Sent, messages.single().status)
        assertEquals("42", repo.conversations.value.single().lastMessage?.id)
        assertTrue(requests.first { it.url.encodedPath == "/conversations/c1/messages" && it.method == "POST" }.body!!.utf8().contains("\"clientId\":\"client-1\""))
    }

    @Test
    fun `a push that arrives before the response does not duplicate the message`() = runBlocking {
        val conv = ConversationDto("c1", isGroup = false, memberIds = listOf("me", "u8"))
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(conv))) }
        routes["GET /conversations/c1/messages"] = { json("[]") }
        val stored = MessageDto("42", "client-1", "c1", "me", 1000, "sent", MessageBodyDto.Text("hello"))
        val repo = repo()
        routes["POST /conversations/c1/messages"] = {
            runBlocking { repo.handle(Frame("message.new", ApiJson.encodeToJsonElement(MessageDto.serializer(), stored))) }
            json(MessageDto.serializer(), stored)
        }
        repo.signIn("0901234567", "123456")
        repo.send("c1", MessageBody.Text("hello"))
        assertEquals(listOf("42"), repo.messages("c1").first().map { it.id })
        // Our own message does not count as unread.
        assertEquals(0, repo.conversations.value.single().unread)
    }

    @Test
    fun `a failed send is marked as failed`() = runBlocking {
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"))))) }
        routes["GET /conversations/c1/messages"] = { json("[]") }
        routes["POST /conversations/c1/messages"] = { json("""{"error":"boom"}""", 500) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        repo.send("c1", MessageBody.Text("hello"))
        assertEquals(MessageStatus.Failed, repo.messages("c1").first().single().status)
    }

    @Test
    fun `a failed message can be sent again with the same clientId`() = runBlocking {
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"))))) }
        routes["GET /conversations/c1/messages"] = { json("[]") }
        routes["POST /conversations/c1/messages"] = { json("""{"error":"boom"}""", 500) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        repo.send("c1", MessageBody.Text("hello"))
        val failed = repo.messages("c1").first().single()
        assertEquals(MessageStatus.Failed, failed.status)

        routes["POST /conversations/c1/messages"] = {
            json(MessageDto.serializer(), MessageDto("42", "client-1", "c1", "me", 1000, "sent", MessageBodyDto.Text("hello")))
        }
        repo.retry("c1", failed.id)
        eventually { runBlocking { repo.messages("c1").first() }.singleOrNull()?.id == "42" }
        assertEquals(MessageStatus.Sent, repo.messages("c1").first().single().status)
        val posts = requests.filter { it.method == "POST" && it.url.encodedPath == "/conversations/c1/messages" }
        assertEquals(2, posts.size)
        assertTrue(posts.all { it.body!!.utf8().contains("\"clientId\":\"client-1\"") })
    }

    @Test
    fun `change password reports the server's reason`() = runBlocking {
        val repo = repo()
        repo.signIn("0901234567", "123456")
        routes["POST /me/password"] = { json("""{"error":"wrong_password"}""", 400) }
        assertEquals("wrong_password", repo.changePassword("nope12", "newpass1"))
        // A wrong current password is not an expired session: still signed in.
        assertEquals("me", repo.currentUser.value?.id)
        routes["POST /me/password"] = { noContent() }
        assertNull(repo.changePassword("123456", "newpass1"))
    }

    @Test
    fun `messages missed while offline are announced after reconnecting`() = runBlocking {
        val old = MessageDto("1", "a", "c1", "me", 1, "sent", MessageBodyDto.Text("hi"))
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"), lastMessage = old)))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val missed = MessageDto("2", "b", "c1", "u8", 2, "sent", MessageBodyDto.Text("while you were away"))
        routes["GET /conversations"] = {
            json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"), unread = 1, lastMessage = missed))))
        }
        val received = scope.async { repo.incomingMessages.first() }
        delay(100)
        repo.catchUp()
        assertEquals("2", withTimeout(2_000) { received.await() }.id)
    }

    @Test
    fun `messages from others are published for notifications`() = runBlocking {
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"))))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val received = scope.async { repo.incomingMessages.first() }
        delay(100)
        repo.handle(frame("message.new", ApiJson.encodeToString(MessageDto.serializer(), MessageDto("9", "x", "c1", "u8", 1, "sent", MessageBodyDto.Text("hey")))))
        assertEquals("9", withTimeout(2_000) { received.await() }.id)
    }

    @Test
    fun `attachments are uploaded to the presigned url before sending`() = runBlocking {
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"))))) }
        routes["GET /conversations/c1/messages"] = { json("[]") }
        val fileUrl = server.url("/files/u/me/x/photo.jpg").toString()
        routes["POST /uploads"] = { json(UploadResponse.serializer(), UploadResponse(server.url("/files/u/me/x/photo.jpg?sig=s").toString(), fileUrl)) }
        routes["PUT /files/u/me/x/photo.jpg"] = { MockResponse.Builder().code(200).build() }
        routes["POST /conversations/c1/messages"] = { req ->
            assertTrue(req.body!!.utf8().contains("\"type\":\"photo\""))
            json(MessageDto.serializer(), MessageDto("7", "client-1", "c1", "me", 1, "sent", MessageBodyDto.Photo(fileUrl, 4, 3)))
        }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val bytes = byteArrayOf(1, 2, 3)
        repo.sendAttachment("c1", Attachment(Attachment.Kind.Photo, "photo.jpg", "image/jpeg", 3, "content://local", 4, 3) { bytes })

        val put = requests.first { it.method == "PUT" }
        assertEquals(3L, put.bodySize)
        assertEquals(fileUrl, (repo.messages("c1").first().single().body as MessageBody.Photo).url)
    }

    @Test
    fun `several photos arrive in the order they were picked`() = runBlocking {
        routes["GET /conversations/c1/messages"] = { json("[]") }
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"))))) }
        val names = CopyOnWriteArrayList<String>()
        routes["POST /uploads"] = { req ->
            val name = ApiJson.decodeFromString(UploadRequest.serializer(), req.body!!.utf8()).fileName
            json(UploadResponse.serializer(), UploadResponse(server.url("/up/$name").toString(), "http://files/$name"))
        }
        // The first one is the slowest, the second one fails.
        routes["PUT /up/1"] = { Thread.sleep(300); MockResponse.Builder().code(200).build() }
        routes["PUT /up/2"] = { MockResponse.Builder().code(500).build() }
        routes["PUT /up/3"] = { MockResponse.Builder().code(200).build() }
        routes["POST /conversations/c1/messages"] = { req ->
            val sent = ApiJson.decodeFromString(SendMessageRequest.serializer(), req.body!!.utf8())
            names += (sent.body as MessageBodyDto.Photo).url
            json(MessageDto.serializer(), MessageDto("${names.size}", sent.clientId, "c1", "me", names.size.toLong(), "sent", sent.body))
        }
        val ids = java.util.concurrent.atomic.AtomicInteger()
        val repo = repo(newClientId = { "client-${ids.incrementAndGet()}" })
        repo.signIn("0901234567", "123456")
        val jobs = (1..3).map { n ->
            scope.launch(Dispatchers.Unconfined) { repo.sendAttachment("c1", Attachment(Attachment.Kind.Photo, "$n", "image/jpeg", 1, "content://$n", 4, 3) { byteArrayOf(1) }) }
        }
        // All of them show at once, while the first is still uploading.
        assertEquals(3, repo.messages("c1").first().count { it.status == MessageStatus.Sending })
        jobs.forEach { it.join() }
        assertEquals(listOf("http://files/1", "http://files/3"), names)
        assertEquals("content://2", repo.messages("c1").first().single { it.status == MessageStatus.Failed }.let { it.body as MessageBody.Photo }.url)
    }

    private fun text(id: String, text: String, sender: String = "me") = MessageDto(id, "x$id", "c1", sender, id.toLong(), "sent", MessageBodyDto.Text(text))

    @Test
    fun `edited, recalled and deleted messages change in the chat and in the inbox`() = runBlocking {
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"), lastMessage = text("2", "two"))))) }
        routes["GET /conversations/c1/messages"] = { json(ApiJson.encodeToString(listOf(text("1", "one", "u8"), text("2", "two")))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        repo.messages("c1").first { it.size == 2 }
        suspend fun bodies() = repo.messages("c1").first().map { it.body }
        fun last() = repo.conversations.value.single().lastMessage?.body

        routes["PATCH /conversations/c1/messages/2"] = { json(MessageDto.serializer(), text("2", "zwei").copy(editedAt = 9)) }
        repo.editMessage("c1", "2", "zwei")
        assertEquals(listOf(MessageBody.Text("one"), MessageBody.Text("zwei")), bodies())
        assertEquals(MessageBody.Text("zwei"), last())
        assertTrue(repo.messages("c1").first().last().edited)

        // The other person takes theirs back.
        repo.handle(frame("message.updated", """{"id":"1","clientId":"x1","conversationId":"c1","senderId":"u8","sentAt":1,"status":"sent","body":{"type":"text","text":""},"recalled":true}"""))
        assertEquals(MessageBody.Recalled, bodies().first())
        // One we do not have does not appear out of nowhere.
        repo.handle(frame("message.updated", ApiJson.encodeToString(text("7", "unknown"))))
        assertEquals(2, bodies().size)

        routes["DELETE /conversations/c1/messages/2"] = { noContent() }
        routes["GET /conversations/c1"] = { json(ConversationDto.serializer(), ConversationDto("c1", false, memberIds = listOf("me", "u8"), lastMessage = text("1", "").copy(recalled = true))) }
        repo.deleteMessage("c1", "2")
        assertEquals(listOf<MessageBody>(MessageBody.Recalled), bodies())
        assertEquals(MessageBody.Recalled, last())
        // Our other phone deleted the last one.
        repo.handle(frame("message.hidden", """{"messageId":"1","conversationId":"c1"}"""))
        assertEquals(emptyList<MessageBody>(), bodies())

        routes["POST /conversations/c1/messages/2/recall"] = { json("""{"error":"message_recalled"}""", 409) }
        assertTrue(runCatching { repo.recallMessage("c1", "2") }.isFailure)
        routes["DELETE /conversations/c1/messages/2"] = { json("""{"error":"boom"}""", 500) }
        assertTrue(runCatching { repo.deleteMessage("c1", "2") }.isFailure)
    }

    @Test
    fun `a message deleted on another phone while offline is gone after reconnecting`() = runBlocking {
        routes["GET /conversations/c1/messages"] = { json(ApiJson.encodeToString(listOf(text("1", "one"), text("2", "two"), text("3", "three")))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        repo.messages("c1").first { it.size == 3 }
        // The page starts at the second message; the first is older than that, so it is kept.
        routes["GET /conversations/c1/messages"] = { json(ApiJson.encodeToString(listOf(text("2", "two")))) }
        repo.catchUp()
        assertEquals(listOf("1", "2"), repo.messages("c1").first().map { it.id })
    }

    @Test
    fun `groups can be renamed, get a photo, and disappear when we leave or are removed`() = runBlocking {
        val group = ConversationDto("g1", true, "Team", listOf("me", "u8"), ownerId = "me")
        routes["GET /users/known"] = { json(ApiJson.encodeToString(listOf(me, tram))) }
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(group, group.copy(id = "g2")))) }
        routes["POST /uploads"] = { json(UploadResponse.serializer(), UploadResponse(server.url("/up").toString(), "/files/g.jpg")) }
        routes["PUT /up"] = { MockResponse.Builder().code(200).build() }
        routes["PATCH /conversations/g1"] = { req ->
            val change = ApiJson.decodeFromString(UpdateGroupRequest.serializer(), req.body!!.utf8())
            json(ConversationDto.serializer(), group.copy(title = change.title ?: "Team", avatarUrl = change.avatarUrl?.ifEmpty { null }))
        }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        fun shown() = repo.conversations.value.first { it.id == "g1" }
        repo.renameGroup("g1", " Crew ")
        assertEquals("Crew" to "me", shown().title to shown().ownerId)
        repo.setGroupPhoto("g1", Attachment(Attachment.Kind.Photo, "g.jpg", "image/jpeg", 1, "content://g", 4, 3) { byteArrayOf(1) })
        assertEquals(server.url("/files/g.jpg").toString(), shown().avatarUrl)
        repo.setGroupPhoto("g1", null)
        assertNull(shown().avatarUrl)

        routes["DELETE /conversations/g1/members/u8"] = { json("""{"error":"not_owner"}""", 403) }
        assertTrue(runCatching { repo.removeMember("g1", "u8") }.isFailure)
        assertEquals(listOf("me", "u8"), shown().memberIds)
        routes["DELETE /conversations/g1/members/u8"] = { noContent() }
        repo.removeMember("g1", "u8")
        assertEquals(listOf("me"), shown().memberIds)

        routes["DELETE /conversations/g1/members/me"] = { noContent() }
        repo.leaveGroup("g1")
        assertEquals(listOf("g2"), repo.conversations.value.map { it.id })
        repo.handle(frame("conversation.removed", """{"conversationId":"g2"}"""))
        assertTrue(repo.conversations.value.isEmpty())
    }

    @Test
    fun `lookup returns null for unknown numbers`() = runBlocking {
        routes["GET /users/lookup"] = { req ->
            if (req.url.queryParameter("phone") == "+84888999000") json(UserDto.serializer(), tram) else json("""{"error":"not_found"}""", 404)
        }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        assertEquals("u8", repo.findByPhone("+84888999000")?.id)
        assertNull(repo.findByPhone("+84900000000"))
    }

    @Test
    fun `finding by username keeps the number hidden, by phone passes it on when adding`() = runBlocking {
        routes["GET /users/lookup"] = { req ->
            when {
                req.url.queryParameter("phone") == "+84888999000" -> json(UserDto.serializer(), tram.copy(username = "tram"))
                else -> json("""{"error":"not_found"}""", 404)
            }
        }
        routes["GET /users/search"] = { req ->
            val found = if (req.url.queryParameter("q") == "tra") listOf(tram.copy(phone = "", username = "tram")) else emptyList()
            json(ApiJson.encodeToString(found))
        }
        routes["POST /friend-requests"] = { json(FriendDto.serializer(), FriendDto(tram.copy(phone = "", username = "tram"), "outgoing", 5)) }
        val repo = repo()
        repo.signIn("0901234567", "123456")

        assertEquals(emptyList<Any>(), repo.searchUsers("nobody"))
        val found = repo.searchUsers("tra").single()
        assertEquals("tram" to "", found.username to found.phone)
        repo.requestFriend("u8")
        assertFalse(requests.last { it.method == "POST" }.body!!.utf8().contains("phone"))
        assertEquals(listOf(FriendRequest("u8", incoming = false, sentAt = 5)), repo.friendRequests.value)
        assertEquals(emptySet<String>(), repo.friendIds.value)

        routes["POST /conversations/direct"] = { json(ConversationDto.serializer(), ConversationDto("c9", false, memberIds = listOf("me", "u8"))) }
        repo.findByPhone("+84888999000")
        repo.searchUsers("tra")
        assertEquals("A number we typed stays known", "+84888999000", repo.users.value["u8"]?.phone)
        repo.requestFriend("u8")
        assertTrue(requests.last { it.method == "POST" }.body!!.utf8().contains("+84888999000"))
        repo.openDirect("u8")
        assertTrue(requests.last { it.method == "POST" }.body!!.utf8().contains("+84888999000"))
    }

    @Test
    fun `friend requests are loaded, answered and refused by the server`() = runBlocking {
        val minh = UserDto("u1", "Minh", username = "minh")
        routes["GET /friend-requests"] = { json(ApiJson.encodeToString(listOf(FriendDto(tram, "incoming", 9), FriendDto(minh, "outgoing", 3)))) }
        routes["POST /friend-requests/u8/accept"] = { json(FriendDto.serializer(), FriendDto(tram, "friend", 10)) }
        routes["DELETE /friend-requests/u1"] = { noContent() }
        routes["DELETE /contacts/u8"] = { noContent() }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        assertEquals(listOf("u8" to true, "u1" to false), repo.friendRequests.value.map { it.userId to it.incoming })
        assertEquals("Minh", repo.users.value["u1"]?.name)

        repo.acceptFriend("u8")
        assertEquals(setOf("u8"), repo.friendIds.value)
        repo.removeFriendRequest("u1")
        assertEquals(emptyList<FriendRequest>(), repo.friendRequests.value)
        repo.removeFriend("u8")
        assertEquals(emptySet<String>(), repo.friendIds.value)
    }

    @Test
    fun `accepting a request that was taken back removes it`() = runBlocking {
        routes["GET /friend-requests"] = { json(ApiJson.encodeToString(listOf(FriendDto(tram, "incoming", 9)))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        assertTrue(runCatching { repo.acceptFriend("u8") }.isFailure) // 404
        assertEquals(emptyList<FriendRequest>(), repo.friendRequests.value)
        assertEquals(emptySet<String>(), repo.friendIds.value)
    }

    @Test
    fun `pushed changes about friends update the lists and announce what is news`() = runBlocking {
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val news = CopyOnWriteArrayList<FriendNews>()
        val job = scope.launch(Dispatchers.Unconfined) { repo.friendNews.collect { news += it } }
        suspend fun push(relation: String) = repo.handle(frame("friend.updated", ApiJson.encodeToString(FriendDto.serializer(), FriendDto(tram, relation, 7))))

        push("incoming")
        push("incoming")
        assertEquals(listOf(FriendRequest("u8", incoming = true, sentAt = 7)), repo.friendRequests.value)
        // We accepted on another phone: no news.
        push("friend")
        assertEquals(setOf("u8"), repo.friendIds.value)
        push("none")
        push("outgoing")
        push("friend")
        eventually { news.size == 2 }
        assertTrue(news[0] is FriendNews.Requested && news[1] is FriendNews.Accepted)
        assertEquals("Tram", news[0].user.name)

        // Missed while offline: found out after reconnecting.
        push("outgoing")
        val minh = UserDto("u1", "Minh", username = "minh")
        routes["GET /contacts"] = { json(ApiJson.encodeToString(listOf(tram))) }
        routes["GET /friend-requests"] = { json(ApiJson.encodeToString(listOf(FriendDto(minh, "incoming", 9)))) }
        repo.catchUp()
        eventually { news.size == 4 }
        assertEquals(listOf("Tram" to true, "Minh" to false), news.drop(2).map { it.user.name to (it is FriendNews.Accepted) })
        job.cancel()
    }

    @Test
    fun `username changes and sign-up errors come from the server`() = runBlocking {
        routes["POST /auth/signup"] = { json("""{"error":"username_taken"}""", 409) }
        val repo = repo()
        assertEquals(AuthResult.UsernameTaken, repo.signUp("A", "0901234567", "123456", "@Tram"))
        assertTrue(requests.last().body!!.utf8().contains("\"username\":\"tram\""))
        assertEquals(AuthResult.InvalidUsername, repo.signUp("A", "0901234567", "123456", "x"))

        repo.signIn("0901234567", "123456")
        routes["PATCH /me"] = { json("""{"error":"username_taken"}""", 409) }
        assertEquals("username_taken", repo.changeUsername("tram"))
        routes["PATCH /me"] = { json(UserDto.serializer(), me.copy(username = "duong")) }
        assertNull(repo.changeUsername("duong"))
        assertEquals("duong", repo.currentUser.value?.username)
        // Only the username is sent, so the name and bio stay as they are.
        assertEquals("""{"username":"duong"}""", requests.last { it.method == "PATCH" }.body!!.utf8())
    }

    @Test
    fun `a group update adds the group, names its members and keeps local details`() = runBlocking {
        val group = ConversationDto("g1", isGroup = true, title = "Team", memberIds = listOf("me", "u2"))
        routes["GET /users/known"] = { json(ApiJson.encodeToString(listOf(me, UserDto("u2", "Ngoc")))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")

        // Someone added us to a group.
        repo.handle(frame("conversation.updated", ApiJson.encodeToString(ConversationDto.serializer(), group)))
        assertEquals(listOf("g1"), repo.conversations.value.map { it.id })

        // Then someone we do not know joins it while a member is typing.
        repo.handle(frame("typing", """{"conversationId":"g1","userId":"u2"}"""))
        routes["GET /users/known"] = { json(ApiJson.encodeToString(listOf(me, UserDto("u2", "Ngoc"), tram))) }
        repo.handle(frame("conversation.updated", ApiJson.encodeToString(ConversationDto.serializer(), group.copy(memberIds = listOf("me", "u2", "u8")))))
        val updated = repo.conversations.value.single()
        assertEquals(listOf("me", "u2", "u8"), updated.memberIds)
        assertEquals("u2", updated.typingUserId)
        assertEquals("Tram", repo.users.value["u8"]?.name)
    }

    @Test
    fun `adding members sends their ids and applies the answer`() = runBlocking {
        val group = ConversationDto("g1", isGroup = true, title = "Team", memberIds = listOf("me", "u2"))
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(group))) }
        routes["GET /users/known"] = { json(ApiJson.encodeToString(listOf(me, tram, UserDto("u2", "Ngoc")))) }
        routes["POST /conversations/g1/members"] = { json(ConversationDto.serializer(), group.copy(memberIds = listOf("me", "u2", "u8"))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")
        repo.addMembers("g1", listOf("u8", "u8"))
        assertEquals("""{"memberIds":["u8"]}""", requests.first { it.url.encodedPath.endsWith("/members") }.body!!.utf8())
        assertEquals(listOf("me", "u2", "u8"), repo.conversations.value.single().memberIds)

        routes["POST /conversations/g1/members"] = { json("""{"error":"member_not_found"}""", 404) }
        assertTrue(runCatching { repo.addMembers("g1", listOf("nobody")) }.isFailure)
    }

    @Test
    fun `pushed events update typing, presence, status and calls`() = runBlocking {
        val last = MessageDto("5", "x", "c1", "me", 1, "sent", MessageBodyDto.Text("hi"))
        routes["GET /conversations"] = { json(ApiJson.encodeToString(listOf(ConversationDto("c1", false, memberIds = listOf("me", "u8"), lastMessage = last)))) }
        routes["GET /users/known"] = { json(ApiJson.encodeToString(listOf(me, tram))) }
        val repo = repo()
        repo.signIn("0901234567", "123456")

        repo.handle(frame("typing", """{"conversationId":"c1","userId":"u8"}"""))
        assertEquals("u8", repo.conversations.value.single().typingUserId)

        repo.handle(frame("presence", """{"userId":"u8","online":true}"""))
        assertTrue(repo.users.value["u8"]!!.online)

        repo.handle(frame("message.status", """{"messageId":"5","conversationId":"c1","status":"seen"}"""))
        assertEquals(MessageStatus.Seen, repo.conversations.value.single().lastMessage?.status)

        repo.handle(frame("message.new", """{"id":"6","clientId":"y","conversationId":"c1","senderId":"u8","sentAt":2,"status":"sent","body":{"type":"text","text":"yo"}}"""))
        val conv = repo.conversations.value.single()
        assertEquals(1, conv.unread)
        assertNull("A new message from the typist clears the indicator", conv.typingUserId)

        val signal = scope.async { repo.callSignals.first() }
        delay(50)
        repo.handle(frame("call.offer", """{"callId":"k1","conversationId":"c1","video":true,"sdp":"v=0","fromUserId":"u8"}"""))
        assertEquals(CallSignal.Offer("k1", "c1", true, "v=0", "u8"), signal.await())
    }

    @Test
    fun `a call that never opened the call screen still shows up in the history`() = runBlocking {
        val repo = repo()
        repo.signIn("0901234567", "123456")
        eventually { repo.synced.value }
        assertEquals(emptyList<Any>(), repo.calls.value)
        routes["GET /calls"] = { json(ApiJson.encodeToString(listOf(CallLogDto("k1", "c1", "missed", video = true, at = 5, durationSec = 0, answered = false)))) }
        repo.handle(frame("call.end", """{"callId":"k1","reason":"cancelled"}"""))
        eventually { repo.calls.value.singleOrNull()?.direction == CallDirection.Missed }
    }

    @Test
    fun `group call frames become signals that name the other participant`() = runBlocking {
        val repo = repo()
        repo.signIn("0901234567", "123456")
        val signals = mutableListOf<CallSignal>()
        val job = scope.launch { repo.callSignals.collect { signals += it } }
        delay(50)
        repo.handle(frame("call.ring", """{"callId":"k1","conversationId":"c1","video":true,"fromUserId":"u8"}"""))
        repo.handle(frame("call.participants", """{"callId":"k1","requestId":"r1","conversationId":"c1","video":true,"userIds":["u8"]}"""))
        repo.handle(frame("call.joined", """{"callId":"k1","userId":"u9"}"""))
        repo.handle(frame("call.offer", """{"callId":"k1","conversationId":"c1","video":true,"sdp":"v=0","fromUserId":"u9","toUserId":"me"}"""))
        repo.handle(frame("call.ice", """{"callId":"k1","candidate":{"sdpMid":"0","sdpMLineIndex":0,"candidate":"x"},"fromUserId":"u9","toUserId":"me"}"""))
        repo.handle(frame("call.left", """{"callId":"k1","userId":"u9"}"""))
        delay(50)
        job.cancel()
        assertEquals(
            listOf(
                CallSignal.Ring("k1", "c1", true, "u8"),
                CallSignal.Participants("k1", "r1", "c1", true, listOf("u8")),
                CallSignal.Joined("k1", "u9"),
                CallSignal.Offer("k1", "c1", true, "v=0", "u9", peerId = "u9"),
                CallSignal.Ice("k1", "0", 0, "x", peerId = "u9"),
                CallSignal.Left("k1", "u9"),
            ),
            signals,
        )
    }

    @Test
    fun `a group call is joined again when the connection comes back`() = runBlocking {
        val received = CopyOnWriteArrayList<Frame>()
        val sockets = CopyOnWriteArrayList<WebSocket>()
        routes["GET /ws"] = {
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets += webSocket
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = ApiJson.decodeFromString(Frame.serializer(), text)
                    if (!frame.type.startsWith("call.")) return
                    received += frame
                    // A call was already running there, so joining "new" lands in "live".
                    webSocket.send("""{"type":"call.participants","data":{"callId":"live","requestId":"new","conversationId":"g1","video":false,"userIds":["u8"]}}""")
                }
            }).build()
        }
        val repo = repo(socket = true)
        repo.signIn("0901234567", "123456")
        eventually { sockets.size == 1 }
        val joined = scope.async { repo.callSignals.first { it is CallSignal.Participants } }
        delay(50)
        repo.sendCallSignal(CallSignal.Join("new", "g1", false))
        joined.await()

        sockets.single().close(1001, "restart")
        eventually { received.size == 2 }
        val events = received.map { ApiJson.decodeFromJsonElement(CallJoinEvent.serializer(), it.data) }
        assertEquals(listOf(CallJoinEvent("new", "g1", false), CallJoinEvent("live", "g1", false, rejoin = true)), events)

        repo.sendCallSignal(CallSignal.Leave("live"))
        eventually { received.last().type == "call.leave" }
        sockets.last().close(1001, "restart")
        eventually { sockets.size == 3 }
        delay(200)
        assertEquals("Not joined again after leaving", 3, received.size)
    }
}
