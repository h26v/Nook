package vn.ltdd.nook.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.ChatRepository

/** Top-level screens. The open conversation is not one of them; see [AppViewModel.openChatId]. */
sealed interface Screen {
    /** Shown while the saved session is being read, before it is known whether to show Welcome or Home. */
    data object Starting : Screen
    data object Welcome : Screen
    data class Auth(val signUp: Boolean) : Screen
    data object Home : Screen
    data object NewChat : Screen
    data object NewGroup : Screen
    data class GroupMembers(val conversationId: String) : Screen
    /**
     * [incomingCallId] is set when the screen answers an incoming call. [id] is unique per opened call screen,
     * so its ViewModel key stays the same through rotation and exit animations but differs between calls.
     */
    data class Call(
        val conversationId: String,
        val video: Boolean,
        val group: Boolean = false,
        val incomingCallId: String? = null,
        val id: String = java.util.UUID.randomUUID().toString(),
    ) : Screen
    data object EditProfile : Screen
}

/**
 * Holds the navigation stack, the selected tab and the open conversation. Because it lives in a
 * ViewModel, everything survives rotation (when the Activity is recreated).
 *
 * Keeping "which chat is open" outside the stack lets one state render two ways:
 * full-screen chat in portrait, or a right-hand pane next to the list in landscape.
 */
class AppViewModel(private val repository: ChatRepository, private val calls: CallManager? = null) : ViewModel() {

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Starting))
    val stack: StateFlow<List<Screen>> = _stack.asStateFlow()

    private val _openChatId = MutableStateFlow<String?>(null)
    val openChatId: StateFlow<String?> = _openChatId.asStateFlow()

    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    /** Which calls the history shows. Kept here so it survives rotation between one and two panes. */
    private val _callFilter = MutableStateFlow(CallFilter.All)
    val callFilter: StateFlow<CallFilter> = _callFilter.asStateFlow()

    init {
        viewModelScope.launch {
            combine(repository.currentUser, repository.sessionReady) { user, ready -> (user != null) to ready }
                .collect { (signedIn, ready) ->
                    val root = _stack.value.first()
                    if (signedIn && root != Screen.Home) {
                        // Keeps a call that opened while the session was being restored.
                        _stack.update { stack -> listOf(Screen.Home) + stack.filter { it is Screen.Call } }
                    } else if (!signedIn && ready && root != Screen.Welcome) {
                        _openChatId.value = null
                        _tab.value = 0
                        _callFilter.value = CallFilter.All
                        _stack.value = listOf(Screen.Welcome)
                    }
                }
        }
        // Leaving a group, or being removed from it, closes whatever shows it.
        viewModelScope.launch {
            var known = emptySet<String>()
            repository.conversations.collect { conversations ->
                val ids = conversations.map { it.id }.toSet()
                val gone = known - ids
                known = ids
                if (_openChatId.value in gone) _openChatId.value = null
                _stack.update { stack -> stack.filterNot { it is Screen.GroupMembers && it.conversationId in gone } }
            }
        }
        // An incoming call opens the call screen on top of whatever is showing.
        calls?.let { manager ->
            viewModelScope.launch {
                manager.incoming.collect { call ->
                    if (call == null || repository.currentUser.value == null) return@collect
                    if (_stack.value.any { it is Screen.Call }) return@collect
                    navigate(Screen.Call(call.conversationId, call.video, call.group, call.callId))
                }
            }
        }
    }

    fun navigate(screen: Screen) = _stack.update { it + screen }

    /** Calls everyone in the conversation, or joins the group call that is already running there. */
    fun startCall(conversationId: String, video: Boolean) {
        val group = repository.conversations.value.firstOrNull { it.id == conversationId }?.isGroup == true
        navigate(Screen.Call(conversationId, video, group))
    }

    fun replaceTop(screen: Screen) = _stack.update { it.dropLast(1) + screen }

    fun selectTab(index: Int) {
        _tab.value = index
    }

    fun filterCalls(filter: CallFilter) {
        _callFilter.value = filter
    }

    fun openChat(conversationId: String) {
        repository.markRead(conversationId)
        _openChatId.value = conversationId
        _tab.value = 0
        // Opening a chat from the "new chat" screen returns to Home so the chat is visible.
        _stack.value = listOf(Screen.Home)
    }

    /** Shows the Friends tab, whatever is open. */
    fun openFriends() {
        _openChatId.value = null
        _tab.value = FRIENDS_TAB
        _stack.value = listOf(Screen.Home)
    }

    /** Opens the direct chat with [userId], creating it on the server first if needed. */
    fun openDirect(userId: String) {
        viewModelScope.launch { runCatching { repository.openDirect(userId) }.onSuccess(::openChat) }
    }

    fun closeChat() {
        _openChatId.value = null
    }

    /** @return false when there is nothing left to go back to (the system then exits the app). */
    fun back(): Boolean {
        val stack = _stack.value
        return when {
            stack.size > 1 -> {
                _stack.value = stack.dropLast(1)
                true
            }
            _openChatId.value != null -> {
                _openChatId.value = null
                true
            }
            stack.last() == Screen.Home && _tab.value != 0 -> {
                _tab.value = 0
                true
            }
            else -> false
        }
    }

    private companion object {
        /** Position of the tab in the bar of HomeScreen. */
        const val FRIENDS_TAB = 1
    }
}
