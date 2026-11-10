package vn.ltdd.nook.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface AuthResult {
    data class Success(val user: User) : AuthResult
    data object InvalidPhone : AuthResult
    data object WrongCredentials : AuthResult
    data object PhoneTaken : AuthResult
}

/**
 * Contract between the UI and the data layer. The current implementation is the in-memory [FakeChatRepository];
 * a back end only needs another implementation backed by REST + WebSocket, with no UI changes.
 */
interface ChatRepository {
    val currentUser: StateFlow<User?>
    val users: StateFlow<Map<String, User>>
    val contactIds: StateFlow<Set<String>>
    val conversations: StateFlow<List<Conversation>>
    val calls: StateFlow<List<CallLog>>

    fun messages(conversationId: String): Flow<List<Message>>

    suspend fun signIn(phone: String, password: String): AuthResult
    suspend fun signUp(name: String, phone: String, password: String): AuthResult
    fun signOut()

    suspend fun send(conversationId: String, body: MessageBody)
    fun markRead(conversationId: String)
    fun togglePin(conversationId: String)

    /** Finds an account by phone number (already normalized to E.164). */
    fun findByPhone(e164: String): User?
    fun addContact(userId: String)

    /** Returns the id of the direct conversation with [userId], creating it if needed. */
    fun openDirect(userId: String): String
    fun createGroup(title: String, memberIds: List<String>): String

    fun updateProfile(name: String, bio: String)
    fun logCall(conversationId: String, video: Boolean, durationSec: Int)
}
