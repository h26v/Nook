package vn.ltdd.nook.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.theme.Nook

data class GroupMembersState(
    val title: String = "",
    val members: List<User> = emptyList(),
    /** Contacts who are not in the group yet. */
    val candidates: List<User> = emptyList(),
    val selected: Set<String> = emptySet(),
    val adding: Boolean = false,
    val failed: Boolean = false,
)

/** Who is in a group, and adding contacts to it. */
class GroupMembersViewModel(private val repository: ChatRepository, private val conversationId: String) : ViewModel() {
    private data class Form(val selected: Set<String> = emptySet(), val adding: Boolean = false, val failed: Boolean = false)

    private val form = MutableStateFlow(Form())

    val state: StateFlow<GroupMembersState> = combine(
        repository.conversations,
        repository.users,
        repository.contactIds,
        form,
    ) { conversations, users, contacts, form ->
        val group = conversations.firstOrNull { it.id == conversationId } ?: return@combine GroupMembersState()
        val byName = compareBy(SearchText.vietnameseOrder) { u: User -> u.shortName }
        val candidates = (contacts - group.memberIds.toSet()).mapNotNull { users[it] }.sortedWith(byName)
        GroupMembersState(
            title = group.title,
            members = group.memberIds.mapNotNull { users[it] }.sortedWith(byName),
            candidates = candidates,
            // Someone else may add a selected person first.
            selected = form.selected intersect candidates.map { it.id }.toSet(),
            adding = form.adding,
            failed = form.failed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupMembersState())

    fun toggle(userId: String) =
        form.update { it.copy(selected = if (userId in it.selected) it.selected - userId else it.selected + userId, failed = false) }

    /** Adds the selected people, then calls [onAdded]. */
    fun add(onAdded: () -> Unit) {
        val chosen = state.value.selected.toList()
        if (chosen.isEmpty() || form.value.adding) return
        form.update { it.copy(adding = true, failed = false) }
        viewModelScope.launch {
            runCatching { repository.addMembers(conversationId, chosen) }
                .onSuccess {
                    form.value = Form()
                    onAdded()
                }
                .onFailure { form.update { it.copy(adding = false, failed = true) } }
        }
    }
}

@Composable
fun GroupMembersScreen(viewModel: GroupMembersViewModel, onBack: () -> Unit, onAdded: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        Column(Modifier.fillMaxSize()) {
            TopBar(state.title, onBack)
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 130.dp)) {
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
                item(key = "membersLabel") {
                    Spacer(Modifier.height(20.dp))
                    SectionLabel(pluralStringResource(R.plurals.members, state.members.size, state.members.size))
                }
                items(state.members, key = { it.id }) { user -> PersonRow(user, onClick = null, modifier = Modifier.animateItem()) }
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
                        stringResource(R.string.error_network),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Nook.Danger,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                NookButton(
                    pluralStringResource(R.plurals.add_members_count, state.selected.size, state.selected.size),
                    onClick = { viewModel.add(onAdded) },
                    enabled = !state.adding,
                    tone = ButtonTone.Light,
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Nook.Mist, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
}
