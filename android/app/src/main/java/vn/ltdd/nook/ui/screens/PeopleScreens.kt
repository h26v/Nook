package vn.ltdd.nook.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.Usernames
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.AvatarStack
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookField
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.UsernameField
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.theme.Nook

/** Result of looking someone up by username or phone number. */
sealed interface LookupResult {
    data object Idle : LookupResult
    data object InvalidPhone : LookupResult
    /** Too short to search for, or something no username contains. */
    data object InvalidQuery : LookupResult
    data object NotFound : LookupResult
    data object Searching : LookupResult
    /** The server could not be reached. */
    data object Failed : LookupResult
    /** Best match first. */
    data class Found(val users: List<User>) : LookupResult
}

data class PeopleState(
    val contacts: List<User> = emptyList(),
    val contactIds: Set<String> = emptySet(),
    /** What was typed to find someone: a username or a phone number. */
    val query: String = "",
    val lookup: LookupResult = LookupResult.Idle,
    val groupName: String = "",
    val selected: Set<String> = emptySet(),
) {
    val canCreateGroup: Boolean get() = groupName.isNotBlank() && selected.size >= 2
}

/** Shared by the "new chat" (friend lookup) and "new group" screens. */
class PeopleViewModel(private val repository: ChatRepository) : ViewModel() {
    private val form = MutableStateFlow(PeopleState())

    /** The lookup in progress. Typing on or searching again replaces it, so an old answer never shows up late. */
    private var lookupJob: Job? = null

    val state: StateFlow<PeopleState> = combine(form, repository.users, repository.contactIds) { f, users, ids ->
        f.copy(contacts = ids.mapNotNull { users[it] }.sortedWith(compareBy(SearchText.vietnameseOrder) { it.shortName }), contactIds = ids)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PeopleState())

    /** Suggests people while a username is typed. A phone number is only looked up when asked for ([lookup]). */
    fun onQuery(v: String) {
        lookupJob?.cancel()
        val query = v.take(24)
        val term = if (isPhone(query)) null else Usernames.searchTerm(query)
        form.update { it.copy(query = query, lookup = if (term == null) LookupResult.Idle else it.lookup.narrowedTo(term)) }
        if (term == null) return
        lookupJob = viewModelScope.launch {
            delay(SUGGEST_DELAY_MS)
            showResult { repository.searchUsers(term) }
        }
    }

    /** Suggestions that still match stay on screen until the new ones arrive, so the list does not flicker. */
    private fun LookupResult.narrowedTo(term: String): LookupResult =
        (this as? LookupResult.Found)?.users?.filter { term in it.username }?.takeIf { it.isNotEmpty() }
            ?.let { LookupResult.Found(it) } ?: LookupResult.Searching

    /** Looks up what was typed right away: a phone number, or part of a username. */
    fun lookup() {
        lookupJob?.cancel()
        val query = form.value.query
        val byPhone = isPhone(query)
        val term = if (byPhone) PhoneNumbers.normalizeVn(query.trim()) else Usernames.searchTerm(query)
        if (term == null) {
            form.update { it.copy(lookup = if (byPhone) LookupResult.InvalidPhone else LookupResult.InvalidQuery) }
            return
        }
        form.update { it.copy(lookup = if (byPhone) LookupResult.Searching else it.lookup.narrowedTo(term)) }
        lookupJob = viewModelScope.launch {
            showResult { if (byPhone) listOfNotNull(repository.findByPhone(term)) else repository.searchUsers(term) }
        }
    }

    /** Usernames start with a letter, so anything that starts like a number is a phone number. */
    private fun isPhone(query: String) = query.trim().firstOrNull()?.let { it.isDigit() || it in "+(" } == true

    private suspend fun showResult(find: suspend () -> List<User>) {
        val result = try {
            find().let { if (it.isEmpty()) LookupResult.NotFound else LookupResult.Found(it) }
        } catch (_: java.io.IOException) {
            LookupResult.Failed
        }
        currentCoroutineContext().ensureActive()
        form.update { it.copy(lookup = result) }
    }

    fun addContact(userId: String) = repository.addContact(userId)

    /** Opens (or creates) the direct chat, then calls [onOpened] with its id. Network errors are ignored. */
    fun openDirect(userId: String, onOpened: (String) -> Unit) {
        viewModelScope.launch { runCatching { repository.openDirect(userId) }.onSuccess(onOpened) }
    }

    fun onGroupName(v: String) = form.update { it.copy(groupName = v.take(48)) }

    fun toggle(userId: String) = form.update { s -> s.copy(selected = if (userId in s.selected) s.selected - userId else s.selected + userId) }

    /** @return false if the form is incomplete; otherwise [onCreated] runs once the server has created the group. */
    fun createGroup(onCreated: (String) -> Unit): Boolean {
        val s = form.value
        if (!s.canCreateGroup) return false
        viewModelScope.launch {
            runCatching { repository.createGroup(s.groupName, s.selected.toList()) }.onSuccess { id ->
                form.value = PeopleState()
                onCreated(id)
            }
        }
        return true
    }

    private companion object {
        /** Wait for a pause in typing instead of asking the server for every letter. */
        const val SUGGEST_DELAY_MS = 300L
    }
}

@Composable
internal fun TopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconCircle(NookIcons.ArrowLeft, stringResource(R.string.back), onBack)
        Spacer(Modifier.width(14.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = Nook.Bone)
    }
}

@Composable
fun NewChatScreen(viewModel: PeopleViewModel, onBack: () -> Unit, onOpenChat: (String) -> Unit, onNewGroup: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val error = when (state.lookup) {
        LookupResult.InvalidPhone -> R.string.error_phone_invalid
        LookupResult.InvalidQuery -> R.string.error_search_short
        else -> null
    }
    Column(Modifier.fillMaxSize().background(Nook.Ink).imePadding()) {
        TopBar(stringResource(R.string.new_chat_title), onBack)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item(key = "lookup") {
                Column(Modifier.padding(horizontal = 22.dp).padding(top = 12.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        NookField(
                            value = state.query,
                            onValueChange = viewModel::onQuery,
                            label = stringResource(R.string.find_friend),
                            placeholder = stringResource(R.string.hint_find_friend),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Search,
                            ),
                            keyboardActions = KeyboardActions(onSearch = { viewModel.lookup() }),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        NookButton(stringResource(R.string.find), viewModel::lookup, tone = ButtonTone.Light)
                    }
                    // Below the row, so a message that wraps does not move the button.
                    AnimatedVisibility(error != null) {
                        Text(
                            error?.let { stringResource(it) }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Nook.Danger,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                        )
                    }
                    AnimatedContent(
                        state.lookup,
                        // The list updates in place while typing; only a different kind of answer is animated.
                        contentKey = { it::class },
                        transitionSpec = { (fadeIn() + slideInVertically { it / 3 }) togetherWith fadeOut() },
                        label = "lookup",
                    ) { result ->
                        when (result) {
                            is LookupResult.Found -> Column(
                                Modifier.padding(top = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                result.users.forEach { user ->
                                    key(user.id) {
                                        FoundCard(
                                            user,
                                            isContact = user.id in state.contactIds,
                                            typed = Usernames.searchTerm(state.query).orEmpty(),
                                            onMessage = { viewModel.openDirect(user.id, onOpenChat) },
                                            onAdd = { viewModel.addContact(user.id) },
                                        )
                                    }
                                }
                            }
                            LookupResult.NotFound, LookupResult.Failed -> Text(
                                stringResource(if (result == LookupResult.Failed) R.string.error_network else R.string.result_not_found),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Nook.Mist,
                                modifier = Modifier.padding(top = 16.dp, start = 4.dp),
                            )
                            else -> Spacer(Modifier.height(0.dp))
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(Nook.Iris.copy(alpha = 0.12f))
                            .border(1.dp, Nook.Iris.copy(alpha = 0.28f), RoundedCornerShape(22.dp))
                            .pressable(onClick = onNewGroup)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Nook.Iris), contentAlignment = Alignment.Center) {
                            Icon(NookIcons.Users, null, tint = Nook.Ink, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.new_group), style = MaterialTheme.typography.titleMedium, color = Nook.Bone)
                            Text(stringResource(R.string.new_group_body), style = MaterialTheme.typography.bodySmall, color = Nook.Mist)
                        }
                        Icon(NookIcons.ChevronRight, null, tint = Nook.Mist, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.height(26.dp))
                    Text(stringResource(R.string.contacts_title), style = MaterialTheme.typography.titleMedium, color = Nook.Mist)
                    Spacer(Modifier.height(6.dp))
                }
            }
            items(state.contacts, key = { it.id }) { u ->
                PersonRow(u, onClick = { viewModel.openDirect(u.id, onOpenChat) }, modifier = Modifier.scrollReveal(listState, u.id))
            }
        }
    }
}

@Composable
private fun FoundCard(user: User, isContact: Boolean, typed: String, onMessage: () -> Unit, onAdd: () -> Unit) {
    val inContacts = stringResource(R.string.in_contacts)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(24.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(user, 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(user.name, style = MaterialTheme.typography.titleMedium, color = Nook.Bone)
            Text(
                buildAnnotatedString {
                    val username = Usernames.display(user.username)
                    append(username)
                    // The part that was typed stands out, to show why this person is suggested.
                    val start = if (typed.isEmpty()) -1 else username.indexOf(typed)
                    if (start >= 0) addStyle(SpanStyle(color = Nook.Bone, fontWeight = FontWeight.Bold), start, start + typed.length)
                    if (isContact) append(" · $inContacts")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isContact) Nook.Sea else Nook.Mist,
            )
        }
        if (!isContact) {
            IconCircle(NookIcons.Plus, stringResource(R.string.action_add_contact), onAdd, size = 42.dp)
            Spacer(Modifier.width(8.dp))
        }
        IconCircle(NookIcons.Chat, stringResource(R.string.action_message), onMessage, size = 42.dp, background = Nook.Bone, tint = Nook.Ink, bordered = false)
    }
}

@Composable
fun NewGroupScreen(viewModel: PeopleViewModel, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val chosen = state.contacts.filter { it.id in state.selected }
    Box(Modifier.fillMaxSize().background(Nook.Ink).imePadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(stringResource(R.string.new_group), onBack)
            LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 120.dp)) {
                item(key = "form") {
                    Column(Modifier.padding(horizontal = 22.dp).padding(top = 12.dp)) {
                        NookField(
                            value = state.groupName,
                            onValueChange = viewModel::onGroupName,
                            label = stringResource(R.string.group_name),
                            placeholder = stringResource(R.string.group_name_hint),
                        )
                        Spacer(Modifier.height(24.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.choose_members), style = MaterialTheme.typography.titleMedium, color = Nook.Mist, modifier = Modifier.weight(1f))
                            AnimatedVisibility(chosen.isNotEmpty(), enter = fadeIn() + scaleIn(), exit = fadeOut()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AvatarStack(chosen, 28.dp, max = 4)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Nook.Bone,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                items(state.contacts, key = { it.id }) { u ->
                    val checked = u.id in state.selected
                    PersonRow(u, onClick = { viewModel.toggle(u.id) }, modifier = Modifier.scrollReveal(listState, u.id)) {
                        CheckCircle(checked)
                    }
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Nook.Ink)))
                .navigationBarsPadding()
                .padding(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            NookButton(
                stringResource(R.string.create_group),
                onClick = { viewModel.createGroup(onCreated) },
                enabled = state.canCreateGroup,
                tone = ButtonTone.Light,
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CheckCircle(checked: Boolean) {
    val bg by animateColorAsState(if (checked) Nook.Ember else Color.Transparent, spring(), label = "check")
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, if (checked) Nook.Ember else Nook.Line, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(checked, enter = scaleIn(spring(dampingRatio = 0.5f)) + fadeIn(), exit = fadeOut()) {
            Icon(NookIcons.Check, null, tint = Nook.Ink, modifier = Modifier.size(16.dp))
        }
    }
}

class EditProfileViewModel(private val repository: ChatRepository) : ViewModel() {
    val name = MutableStateFlow("")
    val bio = MutableStateFlow("")
    val username = MutableStateFlow("")

    /** Why the username was not accepted, as a string resource. */
    val usernameError = MutableStateFlow<Int?>(null)
    val saving = MutableStateFlow(false)

    init {
        reset()
    }

    /** Reloads from the current profile (called on close so the next visit starts fresh). */
    fun reset() {
        val me = repository.currentUser.value
        name.value = me?.name.orEmpty()
        bio.value = me?.bio.orEmpty()
        username.value = me?.username.orEmpty()
        usernameError.value = null
    }

    fun onUsername(v: String) {
        username.value = v.filterNot(Char::isWhitespace).take(Usernames.MAX_LENGTH + 1)
        usernameError.value = null
    }

    /** Saves, then calls [onSaved]. A username the server refuses keeps the form open with the reason. */
    fun save(onSaved: () -> Unit) {
        if (saving.value) return
        val handle = Usernames.normalize(username.value)
        if (handle == null) {
            usernameError.value = R.string.error_username_invalid
            return
        }
        saving.value = true
        viewModelScope.launch {
            val error = if (handle == repository.currentUser.value?.username) null else repository.changeUsername(handle)
            saving.value = false
            usernameError.value = when (error) {
                null -> null
                "username_taken" -> R.string.error_username_taken
                "invalid_username" -> R.string.error_username_invalid
                else -> R.string.error_network
            }
            if (error == null) {
                repository.updateProfile(name.value, bio.value)
                onSaved()
            }
        }
    }
}

@Composable
fun EditProfileScreen(viewModel: EditProfileViewModel, me: User?, onDone: () -> Unit) {
    val name by viewModel.name.collectAsStateWithLifecycle()
    val bio by viewModel.bio.collectAsStateWithLifecycle()
    val username by viewModel.username.collectAsStateWithLifecycle()
    val usernameError by viewModel.usernameError.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Nook.Ink).safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconCircle(NookIcons.Close, stringResource(R.string.cancel), onDone)
            Spacer(Modifier.weight(1f))
            NookButton(stringResource(R.string.save), { viewModel.save(onDone) }, tone = ButtonTone.Light, height = 44.dp, enabled = name.isNotBlank() && !saving)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Avatar(me?.copy(name = name.ifBlank { me.name }), 112.dp, showPresence = false)
            Text(stringResource(R.string.edit_profile), style = MaterialTheme.typography.headlineMedium, color = Nook.Bone)
            NookField(
                value = name,
                onValueChange = { viewModel.name.value = it.take(40) },
                label = stringResource(R.string.label_display_name),
                placeholder = stringResource(R.string.hint_name),
                modifier = Modifier.widthIn(max = 520.dp),
            )
            UsernameField(
                value = username,
                onValueChange = viewModel::onUsername,
                label = stringResource(R.string.label_username),
                error = usernameError?.let { stringResource(it) },
                modifier = Modifier.widthIn(max = 520.dp),
            )
            NookField(
                value = bio,
                onValueChange = { viewModel.bio.value = it.take(120) },
                label = stringResource(R.string.label_bio),
                placeholder = stringResource(R.string.hint_bio),
                singleLine = false,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            NookField(
                value = me?.phone?.let(PhoneNumbers::formatVn).orEmpty(),
                onValueChange = {},
                label = stringResource(R.string.label_phone),
                modifier = Modifier.widthIn(max = 520.dp),
            )
        }
    }
}
