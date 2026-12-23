package vn.ltdd.nook.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.R
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.Relation
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.Usernames
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.theme.Nook

data class FriendsState(
    /** Online friends first. */
    val friends: List<User> = emptyList(),
    /** People who asked us, and people we asked, newest first. */
    val incoming: List<User> = emptyList(),
    val outgoing: List<User> = emptyList(),
    /** People for whom a change is on its way to the server. */
    val busy: Set<String> = emptySet(),
    val failed: Boolean = false,
) {
    fun relationTo(userId: String): Relation = when {
        friends.any { it.id == userId } -> Relation.Friend
        incoming.any { it.id == userId } -> Relation.Incoming
        outgoing.any { it.id == userId } -> Relation.Outgoing
        else -> Relation.None
    }
}

/** Friends and friend requests. Shared by the Friends tab and the screen for finding people. */
class FriendsViewModel(private val repository: ChatRepository) : ViewModel() {
    private data class Form(val busy: Set<String> = emptySet(), val failed: Boolean = false)

    private val form = MutableStateFlow(Form())

    val state: StateFlow<FriendsState> = combine(repository.friendIds, repository.friendRequests, repository.users, form) { friends, requests, users, form ->
        val (incoming, outgoing) = requests.partition { it.incoming }
        FriendsState(
            friends = friends.mapNotNull { users[it] }
                .sortedWith(compareByDescending<User> { it.online }.thenBy(SearchText.vietnameseOrder) { it.shortName }),
            incoming = incoming.mapNotNull { users[it.userId] },
            outgoing = outgoing.mapNotNull { users[it.userId] },
            busy = form.busy,
            failed = form.failed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FriendsState())

    fun ask(userId: String) = change(userId) { repository.requestFriend(userId) }
    fun accept(userId: String) = change(userId) { repository.acceptFriend(userId) }

    /** Declines their request, or takes ours back. */
    fun removeRequest(userId: String) = change(userId) { repository.removeFriendRequest(userId) }
    fun unfriend(userId: String) = change(userId) { repository.removeFriend(userId) }

    fun errorShown() = form.update { it.copy(failed = false) }

    /** One change per person at a time. One that fails leaves everything as it was. */
    private fun change(userId: String, block: suspend () -> Unit) {
        if (userId in form.value.busy) return
        form.update { it.copy(busy = it.busy + userId, failed = false) }
        viewModelScope.launch {
            val done = runCatching { block() }
            form.update { it.copy(busy = it.busy - userId, failed = it.failed || done.isFailure) }
        }
    }
}

/** Says so when a change could not be made. */
@Composable
internal fun FriendErrors(state: FriendsState, onShown: () -> Unit) {
    val context = LocalContext.current
    val text = stringResource(R.string.friend_error)
    LaunchedEffect(state.failed) {
        if (state.failed) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            onShown()
        }
    }
}

@Composable
fun FriendsTab(viewModel: FriendsViewModel, onOpenPerson: (User) -> Unit, onFind: () -> Unit, bottomPadding: Dp) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var unfriending by rememberSaveable { mutableStateOf<String?>(null) }
    FriendErrors(state, viewModel::errorShown)

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item(key = "h") {
            TabHeader(stringResource(R.string.friends_title)) {
                IconCircle(NookIcons.Plus, stringResource(R.string.find_friends), onFind, size = 48.dp, background = Nook.Bone, tint = Nook.Ink, bordered = false)
            }
        }
        fun requests(title: Int, people: List<User>, relation: Relation) {
            if (people.isEmpty()) return
            item(key = "t-$relation") { SectionLabel(stringResource(title, people.size), Modifier.animateItem()) }
            items(people, key = { "r-${it.id}" }) { user ->
                FriendCard(user, relation, viewModel, busy = user.id in state.busy, modifier = Modifier.animateItem().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            item(key = "s-$relation") { Spacer(Modifier.height(16.dp)) }
        }
        requests(R.string.friend_requests, state.incoming, Relation.Incoming)
        requests(R.string.friend_requests_sent, state.outgoing, Relation.Outgoing)
        if (state.friends.isEmpty()) {
            item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.friends_empty), style = MaterialTheme.typography.bodyLarge, color = Nook.Mist)
                    Spacer(Modifier.height(18.dp))
                    NookButton(stringResource(R.string.find_friends), onFind, icon = NookIcons.Search)
                }
            }
        } else if (state.incoming.isNotEmpty() || state.outgoing.isNotEmpty()) {
            item(key = "t-friends") { SectionLabel(stringResource(R.string.friends_count, state.friends.size), Modifier.animateItem()) }
        }
        items(state.friends, key = { it.id }) { u ->
            PersonRow(u, onClick = { onOpenPerson(u) }, modifier = Modifier.animateItem().scrollReveal(listState, u.id)) {
                IconCircle(NookIcons.More, stringResource(R.string.friend_options, u.name), { menuFor = u.id }, size = 40.dp, background = Color.Transparent, tint = Nook.Mist, bordered = false)
            }
        }
    }

    state.friends.firstOrNull { it.id == menuFor }?.let { user ->
        ActionSheet(
            listOf(
                SheetAction(NookIcons.Chat, stringResource(R.string.action_message)) { onOpenPerson(user) },
                SheetAction(NookIcons.Close, stringResource(R.string.unfriend), danger = true) { unfriending = user.id },
            ),
            onClose = { menuFor = null },
            title = user.name,
            detail = listOf(Usernames.display(user.username), PhoneNumbers.formatVn(user.phone)).filter { it.isNotEmpty() }.joinToString(" · "),
        )
    }
    state.friends.firstOrNull { it.id == unfriending }?.let { user ->
        ConfirmDialog(
            title = stringResource(R.string.unfriend_title, user.name),
            body = stringResource(R.string.unfriend_body),
            action = stringResource(R.string.unfriend),
            onConfirm = { viewModel.unfriend(user.id) },
            onClose = { unfriending = null },
            dismiss = stringResource(R.string.unfriend_keep),
        )
    }
}

/**
 * Someone who may or may not be a friend, with the one thing to do next: ask, take the request back, answer, or
 * write to them.
 * @param typed the part of the username that was searched for; it stands out, to show why this person is suggested.
 */
@Composable
internal fun FriendCard(
    user: User,
    relation: Relation,
    viewModel: FriendsViewModel,
    busy: Boolean,
    modifier: Modifier = Modifier,
    typed: String = "",
    onMessage: () -> Unit = {},
) {
    val note = when (relation) {
        Relation.None -> null
        Relation.Outgoing -> stringResource(R.string.friend_request_sent)
        Relation.Incoming -> stringResource(R.string.friend_request_received)
        Relation.Friend -> stringResource(R.string.friend_already)
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(24.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(user, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(user.name, style = MaterialTheme.typography.titleMedium, color = Nook.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildAnnotatedString {
                        val username = Usernames.display(user.username)
                        append(username)
                        val start = if (typed.isEmpty()) -1 else username.indexOf(typed)
                        if (start >= 0) addStyle(SpanStyle(color = Nook.Bone, fontWeight = FontWeight.Bold), start, start + typed.length)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Nook.Mist,
                )
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = if (relation == Relation.Outgoing) Nook.Mist else Nook.Sea)
            }
            when (relation) {
                Relation.None -> {
                    Spacer(Modifier.width(10.dp))
                    NookButton(stringResource(R.string.friend_add), { viewModel.ask(user.id) }, enabled = !busy, height = 42.dp)
                }
                Relation.Outgoing -> {
                    Spacer(Modifier.width(10.dp))
                    NookButton(stringResource(R.string.friend_request_cancel), { viewModel.removeRequest(user.id) }, tone = ButtonTone.Ghost, enabled = !busy, height = 42.dp)
                }
                Relation.Friend -> IconCircle(NookIcons.Chat, stringResource(R.string.action_message), onMessage, size = 42.dp, background = Nook.Bone, tint = Nook.Ink, bordered = false)
                Relation.Incoming -> Unit
            }
        }
        if (relation == Relation.Incoming) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NookButton(stringResource(R.string.friend_decline), { viewModel.removeRequest(user.id) }, Modifier.weight(1f), tone = ButtonTone.Ghost, enabled = !busy, height = 42.dp)
                NookButton(stringResource(R.string.friend_accept), { viewModel.accept(user.id) }, Modifier.weight(1f), enabled = !busy, height = 42.dp)
            }
        }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Nook.Mist, modifier = modifier.padding(horizontal = 22.dp, vertical = 6.dp))
}

internal class SheetAction(val icon: ImageVector, val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/** A list of things to do with whatever was pressed. Closes before the chosen one runs. */
@OptIn(ExperimentalMaterial3Api::class) // ModalBottomSheet
@Composable
internal fun ActionSheet(actions: List<SheetAction>, onClose: () -> Unit, title: String? = null, detail: String = "") {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Nook.Ink2) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
            if (title != null) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Nook.Bone)
                    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = Nook.Mist)
                }
            }
            actions.forEach { action ->
                val color = if (action.danger) Nook.Danger else Nook.Bone
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .pressable { onClose(); action.onClick() }
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(action.icon, null, tint = color, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(action.label, style = MaterialTheme.typography.bodyLarge, color = color)
                }
            }
        }
    }
}
