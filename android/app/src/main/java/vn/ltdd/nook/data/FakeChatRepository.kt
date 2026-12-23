package vn.ltdd.nook.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * In-memory mock data source, used for offline demos and unit tests (`nook.backend=fake`).
 * Simulates typing indicators and auto-replies so the chat screen feels alive. Calls are simulated too.
 *
 * @param scope scope for simulated work (auto-replies, message status changes).
 * @param simulateReplies disabled in unit tests so results do not depend on timing.
 * @param profiles keeps the user signed in across restarts; without it every start is signed out.
 */
class FakeChatRepository(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val simulateReplies: Boolean = true,
    private val profiles: ProfileStore? = null,
) : ChatRepository {

    private val minute = 60_000L
    private var idCounter = 1000

    private fun nextId(prefix: String) = "$prefix${idCounter++}"

    private val me = User("me", "Hoàng Dương", "+84901234567", "Android dev, thích cà phê sữa đá.", hue = 22f, online = true, username = "hoangduong")

    private val seedUsers = listOf(
        me,
        User("u1", "Nguyễn Minh Anh", "+84912345678", "Đang chạy deadline", hue = 12f, online = true, username = "nguyenminhanh"),
        User("u2", "Trần Bảo Ngọc", "+84987654321", "Thiết kế giao diện", hue = 275f, username = "tranbaongoc"),
        User("u3", "Lê Quốc Huy", "+84933221100", "Back end, Ktor, Postgres", hue = 165f, online = true, username = "lequochuy"),
        User("u4", "Phạm Thu Hà", "+84977001122", hue = 330f, username = "phamthuha"),
        User("u5", "Võ Gia Bảo", "+84966554433", "Tester bất đắc dĩ", hue = 205f, username = "vogiabao"),
        User("u6", "Đặng Khánh Linh", "+84355667788", hue = 45f, online = true, username = "dangkhanhlinh"),
        User("u7", "Bùi Tuấn Kiệt", "+84702223344", hue = 120f, username = "buituankiet"),
        // Not a friend yet: used to demo "find someone and send a friend request". Accepts after a moment.
        User("u8", "Hồ Ngọc Trâm", "+84888999000", "Mới dùng Nook", hue = 300f, username = "hongoctram"),
        // Has sent us a friend request.
        User("u9", "Phan Nhật Nam", "+84399887766", "Bạn cùng lớp", hue = 90f, username = "phannhatnam"),
    )

    /** Demo passwords keyed by phone number (only ever held in memory by this mock). */
    private val passwords = mutableMapOf("+84901234567" to "123456")

    private val _currentUser = MutableStateFlow<User?>(null)
    override val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    private val _sessionReady = MutableStateFlow(profiles == null)
    override val sessionReady: StateFlow<Boolean> = _sessionReady.asStateFlow()

    // Like the real back end, a stranger's phone number stays hidden until someone looks them up by it.
    private val _users = MutableStateFlow(seedUsers.associate { it.id to if (it.id == "u8" || it.id == "u9") it.copy(phone = "") else it })
    override val users: StateFlow<Map<String, User>> = _users.asStateFlow()

    private val _friendIds = MutableStateFlow(setOf("u1", "u2", "u3", "u4", "u5", "u6", "u7"))
    override val friendIds: StateFlow<Set<String>> = _friendIds.asStateFlow()

    private val _friendRequests = MutableStateFlow(listOf(FriendRequest("u9", incoming = true, sentAt = now() - 90 * minute)))
    override val friendRequests: StateFlow<List<FriendRequest>> = _friendRequests.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _calls = MutableStateFlow<List<CallLog>>(emptyList())
    override val calls: StateFlow<List<CallLog>> = _calls.asStateFlow()

    init {
        seed()
        if (profiles != null) {
            scope.launch {
                val saved = profiles.loadProfile()
                if (saved != null && _currentUser.value == null) setMe(saved)
                _sessionReady.value = true
            }
        }
    }

    private fun setMe(user: User) {
        _users.update { it + (user.id to user) }
        _currentUser.value = user
    }

    private fun msg(conv: String, from: String, body: MessageBody, minutesAgo: Long, status: MessageStatus = MessageStatus.Seen) =
        Message(nextId("m"), conv, from, body, now() - minutesAgo * minute, status)

    private fun text(conv: String, from: String, text: String, minutesAgo: Long) =
        msg(conv, from, MessageBody.Text(text), minutesAgo)

    private fun seed() {
        val threads = mapOf(
            "c1" to listOf(
                text("c1", "u1", "Tối nay nhóm mình chốt màn hình chat nhé?", 190),
                text("c1", "me", "Ok, mình đang làm phần bubble với thanh nhập tin.", 185),
                msg("c1", "u1", MessageBody.Photo(hue = 18f, aspect = 1.4f, caption = "Bản phác thảo hôm qua"), 182),
                text("c1", "me", "Đẹp đó. Thêm chế độ xoay ngang hai cột nữa là đủ ý rubric.", 180),
                msg("c1", "me", MessageBody.FileDoc("rubric-do-an.pdf", 294_600), 179),
                msg("c1", "u1", MessageBody.Voice(14), 12),
                text("c1", "u1", "Mai 9h demo thử với thầy được không?", 6),
            ),
            "c2" to listOf(
                text("c2", "u3", "API đăng nhập bằng số điện thoại xong rồi, trả JWT.", 240),
                text("c2", "u5", "Mình viết unit test cho PhoneNumbers luôn.", 230),
                text("c2", "me", "Tuyệt. Mình nối giao diện vào repository sau.", 225),
                msg("c2", "u1", MessageBody.Photo(hue = 200f, aspect = 0.8f), 60),
                text("c2", "u3", "Nhớ khai báo phần dùng AI trong README nha cả nhóm.", 25),
            ),
            "c3" to listOf(
                text("c3", "me", "Bảng màu mới ổn chưa Ngọc?", 400),
                text("c3", "u2", "Ember trên nền mực nhìn sang lắm. Giữ nhé.", 395),
                msg("c3", "u2", MessageBody.Photo(hue = 275f, aspect = 1.0f, caption = "Moodboard"), 390),
            ),
            "c4" to listOf(
                text("c4", "u6", "Thứ Bảy này ai đi cà phê không?", 1500),
                text("c4", "u4", "Mình! Quán cũ ở Phan Xích Long nhé.", 1490),
                text("c4", "u2", "Cho mình một slot", 1480),
            ),
            "c5" to listOf(text("c5", "u3", "Server deploy xong rồi, link trong nhóm.", 2900)),
            "c6" to listOf(text("c6", "me", "Cảm ơn Hà nhiều nha!", 4300)),
            "c7" to listOf(msg("c7", "u6", MessageBody.Voice(42), 5800)),
            "c8" to listOf(text("c8", "u7", "Gửi mình file báo cáo bản mới nhất với.", 9000)),
        )
        _messages.value = threads

        fun last(id: String) = threads[id]?.lastOrNull()
        _conversations.value = listOf(
            Conversation("c1", listOf("me", "u1"), isGroup = false, pinned = true, unread = 2, lastMessage = last("c1"), hue = 12f),
            Conversation("c2", listOf("me", "u1", "u3", "u5"), isGroup = true, ownerId = "me", title = "Đồ án LTDD", pinned = true, unread = 5, lastMessage = last("c2"), hue = 200f),
            Conversation("c3", listOf("me", "u2"), isGroup = false, pinned = true, lastMessage = last("c3"), hue = 275f),
            Conversation("c4", listOf("me", "u2", "u4", "u6"), isGroup = true, ownerId = "u2", title = "Cà phê thứ Bảy", lastMessage = last("c4"), hue = 35f),
            Conversation("c5", listOf("me", "u3"), isGroup = false, lastMessage = last("c5"), hue = 165f),
            Conversation("c6", listOf("me", "u4"), isGroup = false, lastMessage = last("c6"), hue = 330f),
            Conversation("c7", listOf("me", "u6"), isGroup = false, unread = 1, lastMessage = last("c7"), hue = 45f),
            Conversation("c8", listOf("me", "u7"), isGroup = false, lastMessage = last("c8"), hue = 120f),
        )
        _calls.value = listOf(
            CallLog("k1", "c1", CallDirection.Incoming, video = true, at = now() - 50 * minute, durationSec = 754),
            CallLog("k2", "c3", CallDirection.Missed, video = false, at = now() - 300 * minute, durationSec = 0),
            CallLog("k3", "c2", CallDirection.Outgoing, video = true, at = now() - 1600 * minute, durationSec = 2310),
            CallLog("k4", "c6", CallDirection.Outgoing, video = false, at = now() - 3000 * minute, durationSec = 95),
            CallLog("k6", "c1", CallDirection.Outgoing, video = false, at = now() - 4400 * minute, durationSec = 0, answered = false),
            CallLog("k5", "c5", CallDirection.Missed, video = true, at = now() - 7000 * minute, durationSec = 0),
        )
    }

    override fun messages(conversationId: String): Flow<List<Message>> =
        _messages.map { it[conversationId].orEmpty() }

    override suspend fun signIn(phone: String, password: String): AuthResult {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: return AuthResult.InvalidPhone
        val user = _users.value.values.firstOrNull { it.phone == e164 }
        if (user == null || passwords[e164] != password) return AuthResult.WrongCredentials
        setMe(user)
        profiles?.saveProfile(user)
        return AuthResult.Success(user)
    }

    override suspend fun signUp(name: String, phone: String, password: String, username: String): AuthResult {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: return AuthResult.InvalidPhone
        val handle = if (username.isBlank()) me.username else Usernames.normalize(username) ?: return AuthResult.InvalidUsername
        if (passwords.containsKey(e164)) return AuthResult.PhoneTaken
        if (isTaken(handle)) return AuthResult.UsernameTaken
        // Mock only: a new account takes over the "me" seed data so the demo has conversations.
        val user = me.copy(name = name.trim(), phone = e164, bio = "", username = handle)
        passwords[e164] = password
        setMe(user)
        profiles?.saveProfile(user)
        return AuthResult.Success(user)
    }

    override fun signOut() {
        _currentUser.value = null
        scope.launch { profiles?.saveProfile(null) }
    }

    override suspend fun sendAttachment(conversationId: String, attachment: Attachment) {
        // Nothing to upload: the local copy is shown directly.
        send(conversationId, attachment.toBody(attachment.localUri))
    }

    override fun notifyTyping(conversationId: String) = Unit

    override val callSignals: SharedFlow<CallSignal> = MutableSharedFlow<CallSignal>().asSharedFlow()

    override fun sendCallSignal(signal: CallSignal) = Unit

    override val supportsRealCalls: Boolean = false

    override suspend fun send(conversationId: String, body: MessageBody) {
        val meId = _currentUser.value?.id ?: me.id
        val message = Message(nextId("m"), conversationId, meId, body, now(), MessageStatus.Sending)
        appendMessage(message)
        if (!simulateReplies) {
            setStatus(conversationId, message.id, MessageStatus.Sent)
            return
        }
        scope.launch {
            delay(450)
            setStatus(conversationId, message.id, MessageStatus.Sent)
            simulateReply(conversationId, message.id)
        }
    }

    private val cannedReplies = listOf(
        "Ok luôn!",
        "Nghe hợp lý đó.",
        "Để mình xem rồi báo lại nhé.",
        "Haha, chuẩn.",
        "Gửi mình thêm chi tiết với?",
        "Tuyệt vời, cảm ơn nha.",
    )
    private var replyIndex = 0

    private suspend fun simulateReply(conversationId: String, replyTo: String) {
        val conv = _conversations.value.firstOrNull { it.id == conversationId } ?: return
        val responder = conv.memberIds.firstOrNull { it != "me" } ?: return
        delay(700)
        setStatus(conversationId, replyTo, MessageStatus.Seen)
        updateConversation(conversationId) { it.copy(typingUserId = responder) }
        delay(1600)
        updateConversation(conversationId) { it.copy(typingUserId = null) }
        val text = cannedReplies[replyIndex++ % cannedReplies.size]
        appendMessage(Message(nextId("m"), conversationId, responder, MessageBody.Text(text), now()))
    }

    private fun appendMessage(message: Message) {
        _messages.update { all -> all + (message.conversationId to (all[message.conversationId].orEmpty() + message)) }
        updateConversation(message.conversationId) { it.copy(lastMessage = message) }
    }

    private fun setStatus(conversationId: String, messageId: String, status: MessageStatus) {
        _messages.update { all ->
            val list = all[conversationId].orEmpty().map { if (it.id == messageId) it.copy(status = status) else it }
            all + (conversationId to list)
        }
        updateConversation(conversationId) { c ->
            if (c.lastMessage?.id == messageId) c.copy(lastMessage = c.lastMessage.copy(status = status)) else c
        }
    }

    private fun updateConversation(id: String, transform: (Conversation) -> Conversation) {
        _conversations.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun markRead(conversationId: String) = updateConversation(conversationId) { it.copy(unread = 0) }

    override fun togglePin(conversationId: String) = updateConversation(conversationId) { it.copy(pinned = !it.pinned) }

    override suspend fun findByPhone(e164: String): User? {
        val found = seedUsers.firstOrNull { it.phone == e164 && it.id != me.id } ?: return null
        _users.update { it + (found.id to found) }
        return found
    }

    override suspend fun searchUsers(term: String): List<User> =
        _users.value.values.filter { term in it.username && it.id != me.id }
            .sortedWith(compareByDescending<User> { it.username.startsWith(term) }.thenBy { it.username })

    private fun isTaken(username: String) = seedUsers.any { it.username == username && it.id != me.id }

    override suspend fun requestFriend(userId: String) {
        val request = _friendRequests.value.firstOrNull { it.userId == userId }
        when {
            userId in _friendIds.value || request?.incoming == false -> Unit
            request != null -> acceptFriend(userId)
            else -> {
                _friendRequests.update { listOf(FriendRequest(userId, incoming = false, sentAt = now())) + it }
                if (simulateReplies) scope.launch {
                    delay(4_000)
                    if (_friendRequests.value.any { it.userId == userId }) becomeFriends(userId)
                }
            }
        }
    }

    override suspend fun acceptFriend(userId: String) {
        check(_friendRequests.value.any { it.userId == userId && it.incoming }) { "no request" }
        becomeFriends(userId)
    }

    private fun becomeFriends(userId: String) {
        _friendRequests.update { list -> list.filter { it.userId != userId } }
        _friendIds.update { it + userId }
    }

    override suspend fun removeFriendRequest(userId: String) = _friendRequests.update { list -> list.filter { it.userId != userId } }

    override suspend fun removeFriend(userId: String) = _friendIds.update { it - userId }

    override suspend fun openDirect(userId: String): String {
        _conversations.value.firstOrNull { !it.isGroup && userId in it.memberIds }?.let { return it.id }
        check(userId in _friendIds.value) { "not friends" }
        val user = _users.value[userId]
        val conv = Conversation(nextId("c"), listOf("me", userId), isGroup = false, hue = user?.hue ?: 20f)
        _conversations.update { listOf(conv) + it }
        return conv.id
    }

    override suspend fun createGroup(title: String, memberIds: List<String>): String {
        val conv = Conversation(
            id = nextId("c"),
            memberIds = listOf("me") + memberIds.distinct().filter { it != "me" },
            isGroup = true,
            ownerId = "me",
            title = title.trim(),
            hue = (title.hashCode() and 0x7fffffff) % 360f,
        )
        _conversations.update { listOf(conv) + it }
        return conv.id
    }

    override suspend fun renameGroup(conversationId: String, title: String) =
        updateConversation(conversationId) { it.copy(title = title.trim()) }

    override suspend fun setGroupPhoto(conversationId: String, photo: Attachment?) =
        updateConversation(conversationId) { it.copy(avatarUrl = photo?.localUri) }

    override suspend fun removeMember(conversationId: String, userId: String) =
        updateConversation(conversationId) { it.copy(memberIds = it.memberIds - userId) }

    override suspend fun leaveGroup(conversationId: String) =
        _conversations.update { list -> list.filter { it.id != conversationId } }

    override suspend fun editMessage(conversationId: String, messageId: String, text: String) =
        changeMessages(conversationId) { list ->
            list.map { if (it.id == messageId) it.copy(body = MessageBody.Text(text.trim()), edited = true) else it }
        }

    override suspend fun recallMessage(conversationId: String, messageId: String) =
        changeMessages(conversationId) { list ->
            list.map { if (it.id == messageId) it.copy(body = MessageBody.Recalled, edited = false) else it }
        }

    override suspend fun deleteMessage(conversationId: String, messageId: String) =
        changeMessages(conversationId) { list -> list.filter { it.id != messageId } }

    private fun changeMessages(conversationId: String, change: (List<Message>) -> List<Message>) {
        val changed = change(_messages.value[conversationId].orEmpty())
        _messages.update { it + (conversationId to changed) }
        updateConversation(conversationId) { it.copy(lastMessage = changed.lastOrNull()) }
    }

    override suspend fun addMembers(conversationId: String, memberIds: List<String>) =
        updateConversation(conversationId) { it.copy(memberIds = (it.memberIds + memberIds).distinct()) }

    override fun updateProfile(name: String, bio: String) {
        val user = _currentUser.value ?: return
        val updated = user.copy(name = name.trim().ifEmpty { user.name }, bio = bio.trim())
        setMe(updated)
        scope.launch { profiles?.saveProfile(updated) }
    }

    override suspend fun changeUsername(username: String): String? {
        val user = _currentUser.value ?: return "network"
        val handle = Usernames.normalize(username) ?: return "invalid_username"
        if (isTaken(handle)) return "username_taken"
        val updated = user.copy(username = handle)
        setMe(updated)
        profiles?.saveProfile(updated)
        return null
    }

    override fun logCall(conversationId: String, video: Boolean, durationSec: Int) {
        val log = CallLog(nextId("k"), conversationId, CallDirection.Outgoing, video, now(), durationSec, answered = durationSec > 0)
        _calls.update { listOf(log) + it }
    }
}
