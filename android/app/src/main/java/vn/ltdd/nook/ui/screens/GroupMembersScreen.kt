package vn.ltdd.nook.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
import vn.ltdd.nook.data.User
import vn.ltdd.nook.media.AttachmentSource
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.GroupAvatar
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookField
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.rememberPhotoPicker
import vn.ltdd.nook.ui.theme.Nook

data class GroupMembersState(
    val title: String = "",
    val photoUrl: String? = null,
    val members: List<User> = emptyList(),
    val meId: String = "me",
    val ownerId: String? = null,
    /** Contacts who are not in the group yet. */
    val candidates: List<User> = emptyList(),
    val selected: Set<String> = emptySet(),
    /** A change is on its way to the server. */
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    fun canRemove(userId: String): Boolean = ownerId == meId && userId != meId
}

/** Everything about a group: its name and photo, who is in it, adding and removing people, and leaving. */
class GroupMembersViewModel(
    private val repository: ChatRepository,
    private val conversationId: String,
    private val media: AttachmentSource? = null,
) : ViewModel() {
    private data class Form(val selected: Set<String> = emptySet(), val busy: Boolean = false, val failed: Boolean = false)

    private val form = MutableStateFlow(Form())

    val state: StateFlow<GroupMembersState> = combine(
        repository.conversations,
        repository.users,
        repository.contactIds,
        repository.currentUser,
        form,
    ) { conversations, users, contacts, me, form ->
        val group = conversations.firstOrNull { it.id == conversationId } ?: return@combine GroupMembersState()
        val byName = compareBy(SearchText.vietnameseOrder) { u: User -> u.shortName }
        val candidates = (contacts - group.memberIds.toSet()).mapNotNull { users[it] }.sortedWith(byName)
        GroupMembersState(
            title = group.title,
            photoUrl = group.avatarUrl,
            members = group.memberIds.mapNotNull { users[it] }.sortedWith(byName),
            meId = me?.id ?: "me",
            ownerId = group.ownerId,
            candidates = candidates,
            // Someone else may add a selected person first.
            selected = form.selected intersect candidates.map { it.id }.toSet(),
            busy = form.busy,
            failed = form.failed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupMembersState())

    fun toggle(userId: String) =
        form.update { it.copy(selected = if (userId in it.selected) it.selected - userId else it.selected + userId, failed = false) }

    /** Adds the selected people, then calls [onAdded]. */
    fun add(onAdded: () -> Unit) {
        val chosen = state.value.selected.toList()
        if (chosen.isEmpty()) return
        change {
            repository.addMembers(conversationId, chosen)
            form.update { it.copy(selected = emptySet()) }
            onAdded()
        }
    }

    fun rename(title: String) {
        val clean = title.trim()
        if (clean.isNotEmpty() && clean != state.value.title) change { repository.renameGroup(conversationId, clean) }
    }

    /** @param uri a photo picked on this device. */
    fun setPhoto(uri: String) = change {
        repository.setGroupPhoto(conversationId, media?.photo(uri) ?: throw java.io.IOException("cannot read the photo"))
    }

    fun removePhoto() = change { repository.setGroupPhoto(conversationId, null) }

    fun removeMember(userId: String) = change { repository.removeMember(conversationId, userId) }

    /** The screen closes by itself once the group is gone from the list of conversations. */
    fun leave() = change { repository.leaveGroup(conversationId) }

    fun errorShown() = form.update { it.copy(failed = false) }

    /** One change at a time. A change that fails leaves the group as it was. */
    private fun change(block: suspend () -> Unit) {
        if (form.value.busy) return
        form.update { it.copy(busy = true, failed = false) }
        viewModelScope.launch {
            val done = runCatching { block() }
            form.update { it.copy(busy = false, failed = done.isFailure) }
        }
    }

    companion object {
        const val MAX_TITLE = 48
    }
}

@Composable
fun GroupMembersScreen(viewModel: GroupMembersViewModel, onBack: () -> Unit, onAdded: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val networkError = stringResource(R.string.error_network)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    // A failed "add" is explained next to its button, which stays; the other actions have no such place.
    val toastError = state.failed && state.selected.isEmpty()
    LaunchedEffect(toastError) {
        if (toastError) {
            Toast.makeText(context, networkError, Toast.LENGTH_SHORT).show()
            viewModel.errorShown()
        }
    }

    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(stringResource(R.string.group_info), onBack)
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 130.dp)) {
                item(key = "group") {
                    GroupHeader(state, onRename = { renaming = true }, onPhoto = viewModel::setPhoto, onRemovePhoto = viewModel::removePhoto)
                }
                item(key = "membersLabel") { SectionLabel(pluralStringResource(R.plurals.members, state.members.size, state.members.size)) }
                items(state.members, key = { it.id }) { user ->
                    PersonRow(user, onClick = null, modifier = Modifier.animateItem()) {
                        if (user.id == state.ownerId) {
                            Text(stringResource(R.string.group_owner), style = MaterialTheme.typography.labelMedium, color = Nook.Ember)
                        }
                        if (state.canRemove(user.id)) {
                            IconCircle(NookIcons.Close, stringResource(R.string.remove_member, user.name), { removingId = user.id }, size = 38.dp)
                        }
                    }
                }
                item(key = "leave") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
                        NookButton(
                            stringResource(R.string.leave_group),
                            onClick = { leaving = true },
                            enabled = !state.busy,
                            tone = ButtonTone.Ghost,
                            icon = NookIcons.LogOut,
                            height = 48.dp,
                        )
                    }
                }
                item(key = "addLabel") { SectionLabel(stringResource(R.string.add_members)) }
                if (state.candidates.isEmpty()) {
                    item(key = "nobody") {
                        Text(
                            stringResource(R.string.add_members_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Nook.Mist,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                        )
                    }
                }
                items(state.candidates, key = { "add-${it.id}" }) { user ->
                    PersonRow(user, onClick = { viewModel.toggle(user.id) }, modifier = Modifier.animateItem()) {
                        CheckCircle(user.id in state.selected)
                    }
                }
            }
        }
        AnimatedVisibility(
            state.selected.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Nook.Ink)))
                    .navigationBarsPadding()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.failed) {
                    Text(
                        networkError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Nook.Danger,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                NookButton(
                    pluralStringResource(R.plurals.add_members_count, state.selected.size, state.selected.size),
                    onClick = { viewModel.add(onAdded) },
                    enabled = !state.busy,
                    tone = ButtonTone.Light,
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                )
            }
        }
    }

    if (renaming) RenameDialog(state.title, onRename = viewModel::rename, onClose = { renaming = false })
    if (leaving) {
        ConfirmDialog(
            title = stringResource(R.string.leave_group_title, state.title),
            body = stringResource(R.string.leave_group_body),
            action = stringResource(R.string.leave_group),
            onConfirm = viewModel::leave,
            onClose = { leaving = false },
        )
    }
    state.members.firstOrNull { it.id == removingId }?.let { user ->
        ConfirmDialog(
            title = stringResource(R.string.remove_member_title, user.name),
            body = stringResource(R.string.remove_member_body),
            action = stringResource(R.string.remove_member_action),
            onConfirm = { viewModel.removeMember(user.id) },
            onClose = { removingId = null },
        )
    }
}

@Composable
private fun GroupHeader(state: GroupMembersState, onRename: () -> Unit, onPhoto: (uri: String) -> Unit, onRemovePhoto: () -> Unit) {
    val pickPhoto = rememberPhotoPicker(onPhoto)
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            GroupAvatar(state.members.filter { it.id != state.meId }, 104.dp, photoUrl = state.photoUrl)
            IconCircle(
                NookIcons.Camera,
                stringResource(R.string.change_group_photo),
                { if (!state.busy) pickPhoto() },
                size = 38.dp,
                background = Nook.Bone,
                tint = Nook.Ink,
                bordered = false,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
            if (state.busy) CircularProgressIndicator(color = Nook.Ember, strokeWidth = 3.dp, modifier = Modifier.size(104.dp))
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.title,
                style = MaterialTheme.typography.headlineMedium,
                color = Nook.Bone,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(10.dp))
            IconCircle(NookIcons.Edit, stringResource(R.string.rename_group), onRename, size = 38.dp)
        }
        if (state.photoUrl != null) {
            TextButton(onClick = onRemovePhoto, enabled = !state.busy) { Text(stringResource(R.string.remove_group_photo), color = Nook.Mist) }
        }
    }
}

@Composable
private fun RenameDialog(title: String, onRename: (String) -> Unit, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(title) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Nook.Ink2,
        title = { Text(stringResource(R.string.rename_group), color = Nook.Bone) },
        text = {
            NookField(text, { text = it.take(GroupMembersViewModel.MAX_TITLE) }, stringResource(R.string.group_name), placeholder = stringResource(R.string.group_name_hint))
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { onClose(); onRename(text) }) { Text(stringResource(R.string.save), color = Nook.Bone) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel), color = Nook.Mist) } },
    )
}

/** Asks before something that cannot be undone. */
@Composable
internal fun ConfirmDialog(title: String, body: String, action: String, onConfirm: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Nook.Ink2,
        title = { Text(title, color = Nook.Bone) },
        text = { Text(body, color = Nook.Mist) },
        confirmButton = { TextButton(onClick = { onClose(); onConfirm() }) { Text(action, color = Nook.Danger) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel), color = Nook.Bone) } },
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Nook.Mist, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
}
