package vn.ltdd.nook.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import retrofit2.Response
import vn.ltdd.nook.data.Attachment
import vn.ltdd.nook.data.AuthResult
import vn.ltdd.nook.data.CallLog
import vn.ltdd.nook.data.CallSignal
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.FriendNews
import vn.ltdd.nook.data.FriendRequest
import vn.ltdd.nook.data.IceServer
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.Usernames
import vn.ltdd.nook.data.remote.ApiMappers.toDto
import vn.ltdd.nook.data.remote.ApiMappers.toModel
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * [ChatRepository] backed by the Ktor server: REST for requests, a WebSocket for pushed events.
 *
 * State lives in StateFlows exactly like [vn.ltdd.nook.data.FakeChatRepository], so the UI cannot tell
 * the two apart. Sends are optimistic: a message appears at once with a `local:<clientId>` id and status
 * Sending, then is replaced by the server copy (matched on clientId), whether the HTTP response or the
 * WebSocket push arrives first.
 *
 * @param base OkHttp client without auth; the API client is built on top of it.
 */
class RemoteChatRepository(
    private val baseUrl: String,
    private val tokens: TokenStore,
    private val scope: CoroutineScope,
    private val base: OkHttpClient = OkHttpClient(),
    private val now: () -> Long = System::currentTimeMillis,
    private val newClientId: () -> String = { UUID.randomUUID().toString() },
    /** Disabled in tests that only exercise REST. */
    private val useSocket: Boolean = true,
) : ChatRepository {

    private val api: NookApi = createApi(baseUrl, base, tokens) { scope.launch { clearSession() } }

    private val socket = RealtimeSocket(
        baseUrl = baseUrl,
        client = base,
        scope = scope,
        accessToken = { tokens.current?.access },
        beforeReconnect = { refreshMe() },
        onOpen = {
            scope.launch {
                rejoinGroupCall()
                catchUp()
            }
        },
        onFrame = { frame -> scope.launch { handle(frame) } },
    )

    private val _currentUser = MutableStateFlow<User?>(null)
    override val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    private val _sessionReady = MutableStateFlow(false)
    override val sessionReady: StateFlow<Boolean> = _sessionReady.asStateFlow()

    private val _synced = MutableStateFlow(false)
    override val synced: StateFlow<Boolean> = _synced.asStateFlow()

    private val _users = MutableStateFlow<Map<String, User>>(emptyMap())
    override val users: StateFlow<Map<String, User>> = _users.asStateFlow()

    private val _friendIds = MutableStateFlow<Set<String>>(emptySet())
    override val friendIds: StateFlow<Set<String>> = _friendIds.asStateFlow()

    private val _friendRequests = MutableStateFlow<List<FriendRequest>>(emptyList())
    override val friendRequests: StateFlow<List<FriendRequest>> = _friendRequests.asStateFlow()

    private val _friendNews = MutableSharedFlow<FriendNews>(extraBufferCapacity = 64)
    override val friendNews: Flow<FriendNews> = _friendNews.asSharedFlow()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _calls = MutableStateFlow<List<CallLog>>(emptyList())
    override val calls: StateFlow<List<CallLog>> = _calls.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    private val loaded = ConcurrentHashMap.newKeySet<String>()

    private val _incoming = MutableSharedFlow<Message>(extraBufferCapacity = 64)
    override val incomingMessages: Flow<Message> = _incoming.asSharedFlow()

    private val _callSignals = MutableSharedFlow<CallSignal>(extraBufferCapacity = 64)
    override val callSignals: SharedFlow<CallSignal> = _callSignals.asSharedFlow()
    override val supportsRealCalls: Boolean = true

    /** Sends that failed, keyed by the local message id, so they can be retried with the same clientId. */
    private val failedSends = ConcurrentHashMap<String, PendingSend>()
    private val uploads = ConcurrentHashMap<String, Mutex>()

    private class PendingSend(val conversationId: String, val clientId: String, val work: suspend () -> Unit)

    private val typingClear = ConcurrentHashMap<String, Job>()
    private val lastTypingSent = ConcurrentHashMap<String, Long>()
    private val lastReadSent = ConcurrentHashMap<String, String>()

    private val meId: String get() = _currentUser.value?.id.orEmpty()

    init {
        scope.launch {
            try {
                restoreSession()
            } catch (_: IOException) {
                // The saved session cannot be read: start signed out.
            } finally {
                _sessionReady.value = true
            }
        }
    }

    /**
     * Stays signed in across restarts. The cached profile is shown at once, so neither a slow network nor being
     * offline sends a signed-in user to the welcome page; the server is asked in the background, and only its
     * refusal of the session signs the user out.
     */
    private suspend fun restoreSession() {
        if (tokens.load() == null) return
        val cached = tokens.loadProfile()
        if (cached == null) {
            // Signed in by a version that did not cache the profile: wait for the server this one time.
            if (refreshMe()) startSync()
            return
        }
        setMe(cached.copy(online = true))
        _sessionReady.value = true
        coroutineScope {
            launch { refreshAll() }
            if (refreshMe() && useSocket) socket.start()
        }
    }

    /**
     * Asks the server for the current profile (which also renews an expired access token).
     * @return false when the session is over; true when it is fine or the server could not be reached.
     */
    private suspend fun refreshMe(): Boolean {
        val dto = try {
            api.me()
        } catch (_: HttpException) {
            null
        } catch (_: IOException) {
            null
        }
        // A refused refresh token, or signing out while waiting, has cleared the tokens.
        if (tokens.current == null) return false
        if (dto != null) saveMe(dto)
        return true
    }

    private fun setMe(me: User) {
        _users.update { it + (me.id to me) }
        _currentUser.value = me
    }

    private suspend fun saveMe(dto: UserDto): User {
        val me = dto.toModel().copy(online = true)
        setMe(me)
        try {
            tokens.saveProfile(me)
        } catch (_: IOException) {
            // Only a cache: the next start asks the server instead.
        }
        return me
    }

    private suspend fun startSync() {
        refreshAll()
        if (useSocket) socket.start()
    }

    // ---------------------------------------------------------------- auth

    override suspend fun signIn(phone: String, password: String): AuthResult {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: return AuthResult.InvalidPhone
        return authenticate { api.signIn(SignInRequest(e164, password)) }
    }

    override suspend fun signUp(name: String, phone: String, password: String, username: String): AuthResult {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: return AuthResult.InvalidPhone
        val handle = if (username.isBlank()) null else Usernames.normalize(username) ?: return AuthResult.InvalidUsername
        return authenticate { api.signUp(SignUpRequest(name.trim(), e164, password, handle)) }
    }

    private suspend fun authenticate(call: suspend () -> AuthResponse): AuthResult = try {
        val res = call()
        socket.stop()
        withContext(Dispatchers.IO) { tokens.save(Tokens(res.accessToken, res.refreshToken)) }
        val me = saveMe(res.user)
        startSync()
        AuthResult.Success(me)
    } catch (e: HttpException) {
        when (errorCode(e)) {
            "phone_taken" -> AuthResult.PhoneTaken
            "invalid_phone" -> AuthResult.InvalidPhone
            "username_taken" -> AuthResult.UsernameTaken
            "invalid_username" -> AuthResult.InvalidUsername
            "wrong_credentials" -> AuthResult.WrongCredentials
            else -> if (e.code() == 401) AuthResult.WrongCredentials else AuthResult.NetworkError
        }
    } catch (_: IOException) {
        AuthResult.NetworkError
    }

    override fun signOut() {
        scope.launch { clearSession() }
    }

    private suspend fun clearSession() {
        socket.stop()
        withContext(Dispatchers.IO) { tokens.save(null) }
        activeJoin = null
        callsReload?.cancel()
        _currentUser.value = null
        _synced.value = false
        _users.value = emptyMap()
        _friendIds.value = emptySet()
        _friendRequests.value = emptyList()
        _conversations.value = emptyList()
        _calls.value = emptyList()
        _messages.value = emptyMap()
        loaded.clear()
        lastReadSent.clear()
        failedSends.clear()
    }

    /**
     * Loads everything the home screen shows. Each part fails independently.
     * @param announceNew after a reconnect: publish the newest message of each chat that changed while we were
     *   offline, and what changed about friends, so a notification still appears for what was missed.
     */
    private suspend fun refreshAll(announceNew: Boolean = false) = withContext(scope.coroutineContext) {
        val known = async { runCatching { api.knownUsers() }.getOrNull() }
        // Together, so someone who just accepted is never missing from both.
        val friends = async { runCatching { api.contacts() to api.friendRequests() }.getOrNull() }
        val convs = async { runCatching { api.conversations() }.getOrNull() }
        val calls = async { runCatching { api.calls() }.getOrNull() }
        known.await()?.let { list -> putUsers(list) }
        friends.await()?.let { (contacts, requests) ->
            putUsers(contacts + requests.map { it.user })
            val ids = contacts.map { it.id }.toSet()
            val news = if (announceNew) friendNews(ids, requests) else emptyList()
            _friendIds.value = ids
            _friendRequests.value = requests.map { FriendRequest(it.user.id, it.relation == "incoming", it.at) }
            news.forEach(_friendNews::tryEmit)
        }
        convs.await()?.let { list ->
            val fresh = list.map { it.toModel(baseUrl) }
            if (announceNew) {
                val before = _conversations.value.associateBy { it.id }
                fresh.forEach { c ->
                    val last = c.lastMessage ?: return@forEach
                    val previous = before[c.id]?.lastMessage
                    val isNewer = previous == null || (previous.id != last.id && previous.sentAt < last.sentAt)
                    if (last.senderId != meId && c.unread > 0 && isNewer) _incoming.tryEmit(last)
                }
            }
            _conversations.value = mergeConversations(fresh)
            _synced.value = true
        }
        calls.await()?.let { list -> _calls.value = list.map { it.toModel() } }
    }

    private fun friendNews(friends: Set<String>, requests: List<FriendDto>): List<FriendNews> {
        val before = _friendRequests.value.associate { it.userId to it.incoming }
        val accepted = before.filter { (id, incoming) -> !incoming && id in friends }.keys
        val asked = requests.filter { it.relation == "incoming" && before[it.user.id] != true }.map { it.user.id }
        return accepted.mapNotNull { _users.value[it] }.map(FriendNews::Accepted) + asked.mapNotNull { _users.value[it] }.map(FriendNews::Requested)
    }

    /** After a reconnect: reload lists and the history of conversations already open, then resend what failed. */
    internal suspend fun catchUp() {
        // Still unknown when a session without a cached profile started offline.
        if (_currentUser.value == null && !refreshMe()) return
        refreshAll(announceNew = true)
        loaded.toList().forEach { loadHistory(it) }
        failedSends.keys.toList().forEach { id -> failedSends[id]?.let { retry(it.conversationId, id) } }
    }

    private fun putUsers(list: List<UserDto>) {
        val me = meId
        _users.update { current ->
            current + list.associate { dto ->
                val user = dto.toModel()
                // A number typed into the search is known here before the server records that we know it.
                val phone = user.phone.ifEmpty { current[user.id]?.phone.orEmpty() }
                user.id to user.copy(phone = phone, online = user.online || user.id == me)
            }
        }
    }

    /** Keeps local-only details (typing) when the server list replaces the conversations. */
    private fun mergeConversations(fresh: List<Conversation>): List<Conversation> {
        val old = _conversations.value.associateBy { it.id }
        return fresh.map { c ->
            val prev = old[c.id]
            // Keep an optimistic last message that is newer than what the server knows.
            val last = listOfNotNull(c.lastMessage, prev?.lastMessage?.takeIf { it.id.startsWith(LOCAL) }).maxByOrNull { it.sentAt }
            c.copy(typingUserId = prev?.typingUserId, lastMessage = last)
        }
    }

    // ---------------------------------------------------------------- messages

    override fun messages(conversationId: String): Flow<List<Message>> =
        _messages.map { it[conversationId].orEmpty() }.onStart {
            if (loaded.add(conversationId)) scope.launch { loadHistory(conversationId) }
        }

    private suspend fun loadHistory(conversationId: String) {
        val before = _messages.value[conversationId].orEmpty()
        val page = runCatching { api.messages(conversationId) }.getOrNull() ?: return
        // Deleted on another phone of ours while this one was offline.
        val ids = page.map { it.id }.toSet()
        val from = page.firstOrNull()?.sentAt ?: Long.MIN_VALUE
        before.filter { !it.id.startsWith(LOCAL) && it.sentAt >= from && it.id !in ids }.forEach { dropMessage(conversationId, it.id) }
        page.forEach { upsert(it.toModel(baseUrl), it.clientId) }
    }

    override suspend fun send(conversationId: String, body: MessageBody) {
        val clientId = newClientId()
        addLocal(conversationId, clientId, body)
        val dto = body.toDto()
        if (dto == null) {
            setStatus(conversationId, LOCAL + clientId, MessageStatus.Failed)
            return
        }
        attempt(conversationId, clientId) { deliver(conversationId, clientId, dto) }
    }

    override suspend fun sendAttachment(conversationId: String, attachment: Attachment) {
        val clientId = newClientId()
        addLocal(conversationId, clientId, attachment.toBody(attachment.localUri))
        // One upload at a time per chat (a Mutex is first come, first served), so several photos arrive in order.
        uploads.getOrPut(conversationId) { Mutex() }.withLock {
            attempt(conversationId, clientId) {
                val body = attachment.toBody(upload(attachment)).toDto(attachment.width, attachment.height)!!
                deliver(conversationId, clientId, body)
            }
        }
    }

    /**
     * Runs one send. On failure the message is marked Failed and kept for [retry]; the same clientId is
     * reused, so a retry after a lost response cannot create a duplicate on the server.
     */
    private suspend fun attempt(conversationId: String, clientId: String, work: suspend () -> Unit) {
        val localId = LOCAL + clientId
        try {
            work()
            failedSends.remove(localId)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failedSends[localId] = PendingSend(conversationId, clientId, work)
            setStatus(conversationId, localId, MessageStatus.Failed)
        }
    }

    override suspend fun editMessage(conversationId: String, messageId: String, text: String) =
        onMessageChanged(api.editMessage(conversationId, messageId, EditMessageRequest(text)))

    override suspend fun recallMessage(conversationId: String, messageId: String) =
        onMessageChanged(api.recallMessage(conversationId, messageId))

    override suspend fun deleteMessage(conversationId: String, messageId: String) {
        // The server never got a message that failed to send.
        if (!messageId.startsWith(LOCAL)) api.hideMessage(conversationId, messageId).orThrow()
        failedSends.remove(messageId)
        onMessageHidden(conversationId, messageId)
    }

    /** An edited or recalled message. One we do not show (not loaded, or deleted here) stays that way. */
    private fun onMessageChanged(dto: MessageDto) {
        val message = dto.toModel(baseUrl)
        _messages.update { all ->
            val list = all[message.conversationId] ?: return@update all
            all + (message.conversationId to list.map { if (it.id == message.id) message.copy(status = maxOf(it.status, message.status)) else it })
        }
        updateConversation(message.conversationId) { if (it.lastMessage?.id == message.id) it.copy(lastMessage = message) else it }
    }

    private suspend fun onMessageHidden(conversationId: String, messageId: String) {
        dropMessage(conversationId, messageId)
        // The inbox shows the message before it now. That one may not be loaded here, so the server says which it is.
        if (_conversations.value.firstOrNull { it.id == conversationId }?.lastMessage?.id != messageId) return
        updateConversation(conversationId) { it.copy(lastMessage = _messages.value[conversationId]?.lastOrNull()) }
        runCatching { api.conversation(conversationId) }.onSuccess { onConversationUpdated(it) }
    }

    private fun dropMessage(conversationId: String, messageId: String) =
        _messages.update { all -> all[conversationId]?.let { list -> all + (conversationId to list.filter { it.id != messageId }) } ?: all }

    private fun Response<Unit>.orThrow() {
        if (!isSuccessful) throw HttpException(this)
    }

    override fun retry(conversationId: String, messageId: String) {
        val pending = failedSends.remove(messageId) ?: return
        setStatus(pending.conversationId, messageId, MessageStatus.Sending)
        scope.launch { attempt(pending.conversationId, pending.clientId, pending.work) }
    }

    /** @return the URL the file can be read at. */
    private suspend fun upload(attachment: Attachment): String {
        val bytes = attachment.read()
        val target = api.createUpload(UploadRequest(attachment.fileName, attachment.mimeType, bytes.size.toLong()))
        put(target.uploadUrl, bytes, attachment.mimeType)
        return target.fileUrl
    }

    private suspend fun put(url: String, bytes: ByteArray, mimeType: String) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).put(bytes.toRequestBody(mimeType.toMediaTypeOrNull())).build()
        base.newCall(request).execute().use { res -> if (!res.isSuccessful) throw IOException("upload failed: ${res.code}") }
    }

    /** Stores the message on the server; throws when it cannot (the caller marks it Failed). */
    private suspend fun deliver(conversationId: String, clientId: String, body: MessageBodyDto) {
        val stored = api.send(conversationId, SendMessageRequest(clientId, body))
        upsert(stored.toModel(baseUrl), clientId)
    }

    private fun addLocal(conversationId: String, clientId: String, body: MessageBody) {
        val message = Message(LOCAL + clientId, conversationId, meId, body, now(), MessageStatus.Sending)
        _messages.update { all -> all + (conversationId to (all[conversationId].orEmpty() + message)) }
        updateConversation(conversationId) { it.copy(lastMessage = message) }
    }

    /**
     * Inserts or replaces a server message. Our own message replaces its optimistic copy, so a message
     * never shows twice. Status never moves backwards (a late "sent" does not undo "seen").
     */
    private fun upsert(message: Message, clientId: String) {
        val localId = LOCAL + clientId
        _messages.update { all ->
            val list = all[message.conversationId].orEmpty()
            val existing = list.firstOrNull { it.id == message.id }
            val merged = if (existing != null && existing.status.ordinal > message.status.ordinal && existing.status != MessageStatus.Failed) {
                message.copy(status = existing.status)
            } else {
                message
            }
            val rest = list.filter { it.id != message.id && !(message.senderId == meId && it.id == localId) }
            all + (message.conversationId to (rest + merged).sortedBy { it.sentAt })
        }
        updateConversation(message.conversationId) { c ->
            val last = c.lastMessage
            if (last == null || last.id == localId || last.id == message.id || last.sentAt <= message.sentAt) c.copy(lastMessage = message) else c
        }
    }

    private fun setStatus(conversationId: String, messageId: String, status: MessageStatus) {
        _messages.update { all ->
            all + (conversationId to all[conversationId].orEmpty().map { if (it.id == messageId) it.copy(status = status) else it })
        }
        updateConversation(conversationId) { c ->
            if (c.lastMessage?.id == messageId) c.copy(lastMessage = c.lastMessage.copy(status = status)) else c
        }
    }

    private fun updateConversation(id: String, transform: (Conversation) -> Conversation) {
        _conversations.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun notifyTyping(conversationId: String) {
        val t = now()
        val last = lastTypingSent[conversationId] ?: 0L
        if (t - last < TYPING_THROTTLE_MS) return
        lastTypingSent[conversationId] = t
        sendFrame("typing", TypingEvent.serializer(), TypingEvent(conversationId))
    }

    override fun markRead(conversationId: String) {
        updateConversation(conversationId) { it.copy(unread = 0) }
        val latest = (_messages.value[conversationId].orEmpty().lastOrNull { !it.id.startsWith(LOCAL) }
            ?: _conversations.value.firstOrNull { it.id == conversationId }?.lastMessage?.takeIf { !it.id.startsWith(LOCAL) })
            ?: return
        if (lastReadSent[conversationId] == latest.id) return
        lastReadSent[conversationId] = latest.id
        scope.launch { runCatching { api.markRead(conversationId, ReadRequest(latest.id)) }.onFailure { lastReadSent.remove(conversationId) } }
    }

    override fun togglePin(conversationId: String) {
        val pinned = !(_conversations.value.firstOrNull { it.id == conversationId }?.pinned ?: false)
        updateConversation(conversationId) { it.copy(pinned = pinned) }
        scope.launch {
            runCatching { api.pin(conversationId, PinRequest(pinned)) }.onFailure { updateConversation(conversationId) { it.copy(pinned = !pinned) } }
        }
    }

    // ---------------------------------------------------------------- people and conversations

    override suspend fun findByPhone(e164: String): User? = try {
        val dto = api.lookup(phone = e164)
        putUsers(listOf(dto))
        dto.toModel().takeIf { it.id != meId }
    } catch (e: HttpException) {
        if (e.code() == 404) null else throw IOException("lookup failed: ${e.code()}", e)
    }

    override suspend fun searchUsers(term: String): List<User> = try {
        val found = api.searchUsers(term)
        putUsers(found)
        found.map { it.toModel() }.filter { it.id != meId }
    } catch (e: HttpException) {
        throw IOException("search failed: ${e.code()}", e)
    }

    override suspend fun requestFriend(userId: String) = onFriend(api.requestFriend(AskFriendRequest(userId, knownPhone(userId))))

    override suspend fun acceptFriend(userId: String) {
        try {
            onFriend(api.acceptFriend(userId))
        } catch (e: HttpException) {
            // They took the request back in the meantime.
            if (e.code() == 404) setRelation(userId, "none")
            throw e
        }
    }

    override suspend fun removeFriendRequest(userId: String) {
        api.removeFriendRequest(userId).orThrow()
        _friendRequests.update { list -> list.filter { it.userId != userId } }
    }

    override suspend fun removeFriend(userId: String) {
        api.removeFriend(userId).orThrow()
        _friendIds.update { it - userId }
    }

    /** Someone asked us, accepted, changed their mind, or we did one of those on another phone. */
    private fun onFriend(dto: FriendDto, announce: Boolean = false) {
        val id = dto.user.id
        putUsers(listOf(dto.user))
        val before = _friendRequests.value.firstOrNull { it.userId == id }
        setRelation(id, dto.relation, dto.at)
        val user = _users.value[id]
        if (!announce || user == null) return
        if (dto.relation == "incoming" && before?.incoming != true) _friendNews.tryEmit(FriendNews.Requested(user))
        if (dto.relation == "friend" && before?.incoming == false) _friendNews.tryEmit(FriendNews.Accepted(user))
    }

    private fun setRelation(userId: String, relation: String, at: Long = 0) {
        _friendIds.update { if (relation == "friend") it + userId else it - userId }
        _friendRequests.update { list ->
            val others = list.filter { it.userId != userId }
            if (relation != "incoming" && relation != "outgoing") others
            else (others + FriendRequest(userId, relation == "incoming", at)).sortedByDescending { it.sentAt }
        }
    }

    /** Telling the server that we already know someone's number keeps it visible to us. */
    private fun knownPhone(userId: String): String? = _users.value[userId]?.phone?.ifEmpty { null }

    override suspend fun openDirect(userId: String): String {
        val conv = api.openDirect(DirectRequest(userId, knownPhone(userId))).toModel(baseUrl)
        putConversation(conv)
        return conv.id
    }

    override suspend fun createGroup(title: String, memberIds: List<String>): String {
        val conv = api.createGroup(GroupRequest(title.trim(), memberIds.distinct())).toModel(baseUrl)
        putConversation(conv)
        return conv.id
    }

    override suspend fun addMembers(conversationId: String, memberIds: List<String>) =
        onConversationUpdated(api.addMembers(conversationId, MembersRequest(memberIds.distinct())))

    override suspend fun renameGroup(conversationId: String, title: String) =
        onConversationUpdated(api.updateGroup(conversationId, UpdateGroupRequest(title = title.trim())))

    override suspend fun setGroupPhoto(conversationId: String, photo: Attachment?) =
        onConversationUpdated(api.updateGroup(conversationId, UpdateGroupRequest(avatarUrl = photo?.let { upload(it) }.orEmpty())))

    override suspend fun removeMember(conversationId: String, userId: String) {
        api.removeMember(conversationId, userId).orThrow()
        updateConversation(conversationId) { it.copy(memberIds = it.memberIds - userId) }
    }

    override suspend fun leaveGroup(conversationId: String) {
        val me = _currentUser.value ?: throw IOException("not signed in")
        api.removeMember(conversationId, me.id).orThrow()
        removeConversation(conversationId)
    }

    /** We left the group, or were removed from it. */
    private fun removeConversation(id: String) {
        _conversations.update { list -> list.filter { it.id != id } }
        _messages.update { it - id }
        // If we are added back, the history is loaded again.
        loaded.remove(id)
        failedSends.values.removeAll { it.conversationId == id }
    }

    private fun putConversation(conv: Conversation) {
        _conversations.update { list -> if (list.any { it.id == conv.id }) list.map { if (it.id == conv.id) conv else it } else listOf(conv) + list }
    }

    /** A group we were added to, or one whose members changed. */
    private suspend fun onConversationUpdated(dto: ConversationDto) {
        // Names first, so new members never show up as strangers without a name.
        if (dto.memberIds.any { it !in _users.value }) runCatching { api.knownUsers() }.onSuccess { putUsers(it) }
        putConversation(mergeConversations(listOf(dto.toModel(baseUrl))).single())
    }

    override fun updateProfile(name: String, bio: String) {
        val user = _currentUser.value ?: return
        val updated = user.copy(name = name.trim().ifEmpty { user.name }, bio = bio.trim())
        setMe(updated)
        scope.launch {
            runCatching { api.updateMe(UpdateProfileRequest(updated.name, updated.bio)) }.onSuccess { saveMe(it) }
        }
    }

    override suspend fun changeUsername(username: String): String? = try {
        saveMe(api.updateMe(UpdateProfileRequest(username = username)))
        null
    } catch (e: HttpException) {
        errorCode(e) ?: "network"
    } catch (_: IOException) {
        "network"
    }

    override suspend fun changePassword(current: String, new: String): String? = try {
        val res = api.changePassword(ChangePasswordRequest(current, new))
        if (res.isSuccessful) {
            null
        } else {
            runCatching { res.errorBody()?.string()?.let { ApiJson.decodeFromString(ErrorResponse.serializer(), it).error } }.getOrNull() ?: "network"
        }
    } catch (_: IOException) {
        "network"
    }

    override fun logCall(conversationId: String, video: Boolean, durationSec: Int) = reloadCalls()

    /**
     * The server records calls from signaling: give it a moment, then load the history again. The end of one
     * call is usually noticed twice (the call screen closing and the "call.end" frame), so only the last counts.
     */
    private fun reloadCalls() {
        callsReload?.cancel()
        callsReload = scope.launch {
            delay(CALLS_RELOAD_DELAY_MS)
            runCatching { api.calls() }.onSuccess { list -> if (isActive) _calls.value = list.map { it.toModel() } }
        }
    }

    // ---------------------------------------------------------------- calls

    /** Falls back to the engine's STUN server when the back end is slow or unreachable, so calls still start. */
    override suspend fun iceServers(): List<IceServer> = try {
        withTimeoutOrNull(ICE_SERVERS_TIMEOUT_MS) { api.iceServers() }
            ?.iceServers?.map { IceServer(it.urls, it.username, it.credential) }
            .orEmpty()
    } catch (_: HttpException) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    override fun sendCallSignal(signal: CallSignal) {
        when (signal) {
            is CallSignal.Offer -> sendFrame("call.offer", CallOfferEvent.serializer(), CallOfferEvent(signal.callId, signal.conversationId, signal.video, signal.sdp, toUserId = signal.peerId))
            is CallSignal.Answer -> sendFrame("call.answer", CallOfferEvent.serializer(), CallOfferEvent(signal.callId, signal.conversationId, signal.video, signal.sdp, toUserId = signal.peerId))
            is CallSignal.Ice -> sendFrame("call.ice", CallIceEvent.serializer(), CallIceEvent(signal.callId, IceCandidateDto(signal.sdpMid, signal.sdpMLineIndex, signal.candidate), toUserId = signal.peerId))
            is CallSignal.End -> sendFrame("call.end", CallEndEvent.serializer(), CallEndEvent(signal.callId, signal.reason))
            is CallSignal.Join -> {
                activeJoin = CallJoinEvent(signal.callId, signal.conversationId, signal.video)
                sendFrame("call.join", CallJoinEvent.serializer(), activeJoin!!)
            }
            is CallSignal.Leave -> {
                activeJoin = null
                sendFrame("call.leave", CallMemberEvent.serializer(), CallMemberEvent(signal.callId))
            }
            is CallSignal.Decline -> sendFrame("call.decline", CallMemberEvent.serializer(), CallMemberEvent(signal.callId))
            is CallSignal.Ring, is CallSignal.Participants, is CallSignal.Joined, is CallSignal.Left -> Unit // Only ever received.
        }
    }

    /** The group call we are in, so it can be joined again when the socket comes back. `rejoin` once the server let us in. */
    private var activeJoin: CallJoinEvent? = null

    private var callsReload: Job? = null

    /** The media connections outlive a short network loss, but the server drops us from the call after a while. */
    internal fun rejoinGroupCall() {
        activeJoin?.let { sendFrame("call.join", CallJoinEvent.serializer(), it) }
    }

    private fun <T> sendFrame(type: String, serializer: KSerializer<T>, data: T) {
        socket.send(Frame(type, ApiJson.encodeToJsonElement(serializer, data)))
    }

    // ---------------------------------------------------------------- pushed events

    /** Applies one WebSocket event. Internal so tests can feed frames without a socket. */
    internal suspend fun handle(frame: Frame) {
        fun <T> decode(serializer: KSerializer<T>): T = ApiJson.decodeFromJsonElement(serializer, frame.data)
        when (frame.type) {
            "message.new" -> onNewMessage(decode(MessageDto.serializer()))
            "conversation.updated" -> onConversationUpdated(decode(ConversationDto.serializer()))
            "conversation.removed" -> removeConversation(decode(ConversationRemovedEvent.serializer()).conversationId)
            "friend.updated" -> onFriend(decode(FriendDto.serializer()), announce = true)
            "message.updated" -> onMessageChanged(decode(MessageDto.serializer()))
            "message.hidden" -> decode(MessageHiddenEvent.serializer()).let { onMessageHidden(it.conversationId, it.messageId) }
            "message.status" -> {
                val e = decode(StatusEvent.serializer())
                setStatus(e.conversationId, e.messageId, ApiMappers.statusOf(e.status))
            }
            "typing" -> {
                val e = decode(TypingEvent.serializer())
                if (e.userId == meId) return
                updateConversation(e.conversationId) { it.copy(typingUserId = e.userId) }
                typingClear.remove(e.conversationId)?.cancel()
                typingClear[e.conversationId] = scope.launch {
                    delay(TYPING_VISIBLE_MS)
                    updateConversation(e.conversationId) { if (it.typingUserId == e.userId) it.copy(typingUserId = null) else it }
                }
            }
            "presence" -> {
                val e = decode(PresenceEvent.serializer())
                _users.update { all -> all[e.userId]?.let { all + (e.userId to it.copy(online = e.online)) } ?: all }
            }
            // Signals addressed to us by another participant of a group call name their sender as the peer.
            "call.offer" -> decode(CallOfferEvent.serializer()).let {
                _callSignals.emit(CallSignal.Offer(it.callId, it.conversationId, it.video, it.sdp, it.fromUserId, peerId = if (it.toUserId.isEmpty()) "" else it.fromUserId))
                if (it.toUserId.isEmpty()) ensureConversation(it.conversationId)
            }
            "call.answer" -> decode(CallOfferEvent.serializer()).let {
                _callSignals.emit(CallSignal.Answer(it.callId, it.conversationId, it.video, it.sdp, it.fromUserId, peerId = if (it.toUserId.isEmpty()) "" else it.fromUserId))
            }
            "call.ice" -> decode(CallIceEvent.serializer()).let {
                _callSignals.emit(CallSignal.Ice(it.callId, it.candidate.sdpMid, it.candidate.sdpMLineIndex, it.candidate.candidate, peerId = if (it.toUserId.isEmpty()) "" else it.fromUserId))
            }
            "call.end" -> decode(CallEndEvent.serializer()).let {
                if (activeJoin?.callId == it.callId) activeJoin = null
                _callSignals.emit(CallSignal.End(it.callId, it.reason))
                // Also when this phone never showed the call, e.g. it was missed or answered elsewhere.
                reloadCalls()
            }
            "call.ring" -> decode(CallRingEvent.serializer()).let {
                _callSignals.emit(CallSignal.Ring(it.callId, it.conversationId, it.video, it.fromUserId))
                ensureConversation(it.conversationId)
            }
            "call.participants" -> decode(CallParticipantsEvent.serializer()).let {
                if (activeJoin?.callId == it.requestId) activeJoin = CallJoinEvent(it.callId, it.conversationId, it.video, rejoin = true)
                _callSignals.emit(CallSignal.Participants(it.callId, it.requestId, it.conversationId, it.video, it.userIds))
            }
            "call.joined" -> decode(CallMemberEvent.serializer()).let {
                // Another phone of ours is in the call now.
                if (it.userId == _currentUser.value?.id && activeJoin?.callId == it.callId) activeJoin = null
                _callSignals.emit(CallSignal.Joined(it.callId, it.userId))
            }
            "call.left" -> decode(CallMemberEvent.serializer()).let { _callSignals.emit(CallSignal.Left(it.callId, it.userId)) }
        }
    }

    /** Fetches a conversation someone else just started with us, and its members. */
    private suspend fun ensureConversation(id: String) {
        if (_conversations.value.any { it.id == id }) return
        runCatching { api.knownUsers() }.onSuccess { putUsers(it) }
        runCatching { api.conversation(id) }.onSuccess { putConversation(it.toModel(baseUrl)) }
    }

    private suspend fun onNewMessage(dto: MessageDto) {
        val message = dto.toModel(baseUrl)
        if (_conversations.value.none { it.id == message.conversationId }) {
            // A conversation someone else just started with us: fetch it and its members.
            runCatching { api.conversation(message.conversationId) }.onSuccess { putConversation(it.toModel(baseUrl).copy(unread = 0)) }
            runCatching { api.knownUsers() }.onSuccess { putUsers(it) }
        }
        val isNew = _messages.value[message.conversationId].orEmpty().none { it.id == message.id }
        upsert(message, dto.clientId)
        if (message.senderId != meId && isNew) {
            _incoming.tryEmit(message)
            typingClear.remove(message.conversationId)?.cancel()
            updateConversation(message.conversationId) { c ->
                c.copy(unread = c.unread + 1, typingUserId = if (c.typingUserId == message.senderId) null else c.typingUserId)
            }
        }
    }

    private fun errorCode(e: HttpException): String? = runCatching {
        e.response()?.errorBody()?.string()?.let { ApiJson.decodeFromString(ErrorResponse.serializer(), it).error }
    }.getOrNull()

    private companion object {
        const val LOCAL = "local:"
        const val TYPING_THROTTLE_MS = 3_000L
        const val TYPING_VISIBLE_MS = 4_000L
        const val ICE_SERVERS_TIMEOUT_MS = 5_000L
        const val CALLS_RELOAD_DELAY_MS = 600L
    }
}
