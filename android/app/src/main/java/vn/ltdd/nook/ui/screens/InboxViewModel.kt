package vn.ltdd.nook.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.User
import java.text.Normalizer

data class InboxState(
    val me: User? = null,
    val users: Map<String, User> = emptyMap(),
    val pinned: List<Conversation> = emptyList(),
    val recent: List<Conversation> = emptyList(),
    val query: String = "",
    val matchedConversations: List<Conversation> = emptyList(),
    val matchedPeople: List<User> = emptyList(),
    val onlineContacts: List<User> = emptyList(),
    /** The chats have not loaded yet, so an empty list says nothing. */
    val loading: Boolean = false,
) {
    val searching: Boolean get() = query.isNotBlank()
}

/** Case- and diacritic-insensitive search ("tram" matches "Trâm"). */
object SearchText {
    private val marks = Regex("\\p{Mn}+")

    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").replace('đ', 'd')

    fun matches(haystack: String, query: String): Boolean = fold(haystack).contains(fold(query.trim()))

    /** Vietnamese alphabetical order (a, ă, â, b, ... đ after d), used to sort contacts. */
    val vietnameseOrder: Comparator<String> = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("vi")).let { c ->
        Comparator { a, b -> c.compare(a, b) }
    }
}

class InboxViewModel(private val repository: ChatRepository) : ViewModel() {
    private val query = MutableStateFlow("")

    val state: StateFlow<InboxState> = combine(
        repository.currentUser,
        repository.users,
        repository.conversations,
        repository.contactIds,
        query,
    ) { me, users, conversations, contacts, q ->
        val meId = me?.id ?: "me"
        val sorted = conversations.sortedByDescending { it.activityAt }
        fun titleOf(c: Conversation) = if (c.isGroup) c.title else users[c.memberIds.firstOrNull { it != meId }]?.name.orEmpty()
        val matchedConversations = if (q.isBlank()) emptyList() else sorted.filter { c ->
            val last = (c.lastMessage?.body as? MessageBody.Text)?.text.orEmpty()
            SearchText.matches(titleOf(c), q) || SearchText.matches(last, q)
        }
        val digits = q.filter(Char::isDigit)
        val matchedPeople = if (q.isBlank()) emptyList() else contacts.mapNotNull { users[it] }.filter { u ->
            SearchText.matches(u.name, q) || SearchText.matches(u.username, q.trim().removePrefix("@")) ||
                (digits.length >= 3 && (u.phone.contains(digits) || PhoneNumbers.formatVn(u.phone).replace(" ", "").contains(digits)))
        }
        InboxState(
            me = me,
            users = users,
            pinned = sorted.filter { it.pinned },
            recent = sorted.filter { !it.pinned },
            query = q,
            matchedConversations = matchedConversations,
            matchedPeople = matchedPeople,
            onlineContacts = contacts.mapNotNull { users[it] }.filter { it.online },
        )
    }.combine(repository.synced) { state, synced -> state.copy(loading = !synced) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InboxState())

    fun onQuery(value: String) {
        query.value = value
    }

    fun togglePin(conversationId: String) = repository.togglePin(conversationId)
}
