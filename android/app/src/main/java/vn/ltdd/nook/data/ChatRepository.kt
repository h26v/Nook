package vn.ltdd.nook.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

sealed interface AuthResult {
    data class Success(val user: User) : AuthResult
    data object InvalidPhone : AuthResult
    data object WrongCredentials : AuthResult
    data object PhoneTaken : AuthResult
    data object InvalidUsername : AuthResult
    data object UsernameTaken : AuthResult
    /** The server could not be reached. */
    data object NetworkError : AuthResult
}

/**
 * Contract between the UI and the data layer. Implementations:
 * - [FakeChatRepository]: in-memory demo data, works offline and in unit tests.
 * - [vn.ltdd.nook.data.remote.RemoteChatRepository]: REST + WebSocket against the Ktor back end.
 *
 * `NookApplication` picks one with the `USE_FAKE_BACKEND` build flag; screens never know which.
 * Methods that need the server's answer are `suspend`; fire-and-forget actions update local state
 * at once and sync in the background.
 */
interface ChatRepository {
    val currentUser: StateFlow<User?>

    /**
     * False while the saved session is still being read at launch. Until it turns true, a null [currentUser]
     * means "not known yet", not "signed out".
     */
    val sessionReady: StateFlow<Boolean>

    /** True once the inbox has loaded since signing in; until then an empty [conversations] is not an empty inbox. */
    val synced: StateFlow<Boolean> get() = MutableStateFlow(true)

    val users: StateFlow<Map<String, User>>

    /** People who are friends with the current user. It goes both ways: one asked and the other accepted. */
    val friendIds: StateFlow<Set<String>>

    /** Friend requests waiting for an answer, sent and received, newest first. */
    val friendRequests: StateFlow<List<FriendRequest>>

    /** Requests and answers as they arrive (used for notifications while the app is in the background). */
    val friendNews: Flow<FriendNews> get() = emptyFlow()
    val conversations: StateFlow<List<Conversation>>
    val calls: StateFlow<List<CallLog>>

    fun messages(conversationId: String): Flow<List<Message>>

    suspend fun signIn(phone: String, password: String): AuthResult

    /** @param username blank lets the back end make one from [name]. */
    suspend fun signUp(name: String, phone: String, password: String, username: String = ""): AuthResult
    fun signOut()

    suspend fun send(conversationId: String, body: MessageBody)

    /** Uploads [attachment] and sends it. The message shows at once with the local copy while uploading. */
    suspend fun sendAttachment(conversationId: String, attachment: Attachment)

    /** Changes the text of one of our own messages. Throws when it fails. */
    suspend fun editMessage(conversationId: String, messageId: String, text: String)

    /** Takes one of our own messages back for everyone. Throws when it fails. */
    suspend fun recallMessage(conversationId: String, messageId: String)

    /** Deletes a message for the current user only; the others keep it. Throws when it fails. */
    suspend fun deleteMessage(conversationId: String, messageId: String)

    /** Tells the other members that the current user is typing. Implementations may throttle. */
    fun notifyTyping(conversationId: String)

    fun markRead(conversationId: String)
    fun togglePin(conversationId: String)

    /** Sends a message that failed again. Back ends that never fail sends ignore it. */
    fun retry(conversationId: String, messageId: String) = Unit

    /** New messages from other people as they arrive (used for notifications while the app is in the background). */
    val incomingMessages: Flow<Message> get() = emptyFlow()

    /**
     * Changes the password after checking the current one.
     * @return null on success, otherwise the error: "wrong_password", "weak_password" or "network".
     */
    suspend fun changePassword(current: String, new: String): String? = null

    /**
     * Finds an account by phone number (already normalized to E.164).
     * @return null if nobody has that number.
     * @throws java.io.IOException if the server cannot be reached.
     */
    suspend fun findByPhone(e164: String): User?

    /**
     * Suggests people whose username contains [term] (cleaned with [Usernames.searchTerm]), best match first,
     * without the current user. A phone number is only included when the current user already knows it.
     * @throws java.io.IOException if the server cannot be reached.
     */
    suspend fun searchUsers(term: String): List<User>

    /** Asks [userId] to be friends. If they had asked us already, this accepts. Throws when it fails. */
    suspend fun requestFriend(userId: String)

    /** Accepts the request [userId] sent us. Throws when it fails, also when they have taken it back. */
    suspend fun acceptFriend(userId: String)

    /** Declines the request [userId] sent us, or takes back the one we sent them. Throws when it fails. */
    suspend fun removeFriendRequest(userId: String)

    /** Ends the friendship for both sides; the chat stays. Throws when it fails. */
    suspend fun removeFriend(userId: String)

    /** Returns the id of the direct conversation with [userId], creating it if needed. Only friends can start one. */
    suspend fun openDirect(userId: String): String

    /** The members have to be friends of the current user. */
    suspend fun createGroup(title: String, memberIds: List<String>): String

    /** Adds friends to an existing group; any member may. People already in it are skipped. Throws when it fails. */
    suspend fun addMembers(conversationId: String, memberIds: List<String>)

    /** Any member may rename a group or change its photo; null removes the photo. Both throw when it fails. */
    suspend fun renameGroup(conversationId: String, title: String)
    suspend fun setGroupPhoto(conversationId: String, photo: Attachment?)

    /** Only the owner of a group ([Conversation.ownerId]) may remove others. Throws when it fails. */
    suspend fun removeMember(conversationId: String, userId: String)

    /** Leaves a group, which then disappears from [conversations]. Throws when it fails. */
    suspend fun leaveGroup(conversationId: String)

    fun updateProfile(name: String, bio: String)

    /**
     * Changes the current user's username.
     * @return null on success, otherwise the error: "invalid_username", "username_taken" or "network".
     */
    suspend fun changeUsername(username: String): String?

    /** Records a finished call. The remote back end records calls itself from signaling, so it only refreshes. */
    fun logCall(conversationId: String, video: Boolean, durationSec: Int)

    /** Incoming call signaling (`call.*` events). Empty for back ends without real calls. */
    val callSignals: SharedFlow<CallSignal>

    fun sendCallSignal(signal: CallSignal)

    /** True when calls connect for real (WebRTC over the back end's signaling); false means simulated calls. */
    val supportsRealCalls: Boolean

    /** STUN/TURN servers for the next call. Empty means the call engine uses its built-in STUN server. */
    suspend fun iceServers(): List<IceServer> = emptyList()
}
