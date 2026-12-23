package vn.ltdd.nook.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import vn.ltdd.nook.R
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.ui.AppViewModel
import vn.ltdd.nook.ui.Screen
import vn.ltdd.nook.ui.components.GlassPillNav
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.PillTab
import vn.ltdd.nook.ui.theme.Nook

/**
 * Main screen. Portrait (narrow): full-screen list, with the chat sliding in on top.
 * Landscape or tablet (>= 720dp): two panes, list on the left and chat on the right.
 * Both read the same state from [AppViewModel], so rotating back and forth loses nothing.
 */
@Composable
fun HomeScreen(app: AppViewModel, repository: ChatRepository) {
    val tab by app.tab.collectAsStateWithLifecycle()
    val openChatId by app.openChatId.collectAsStateWithLifecycle()
    val inboxVm: InboxViewModel = viewModel { InboxViewModel(repository) }
    val inbox by inboxVm.state.collectAsStateWithLifecycle()

    // Android 13+: ask once for permission to show message and call notifications.
    val notificationPrefs = vn.ltdd.nook.ui.LocalAppServices.current.notifications
    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> if (!granted) notificationPrefs?.setEnabled(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val missing = android.os.Build.VERSION.SDK_INT >= 33 && notificationPrefs?.enabled?.value == true &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (missing) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    vn.ltdd.nook.ui.LocalAppServices.current.updates?.let { UpdateDialog(it) }

    val requests by repository.friendRequests.collectAsStateWithLifecycle()
    val unread = (inbox.pinned + inbox.recent).sumOf { it.unread }
    val tabs = listOf(
        PillTab(NookIcons.Chat, stringResource(R.string.tab_chats), badge = unread),
        PillTab(NookIcons.Users, stringResource(R.string.tab_friends), badge = requests.count { it.incoming }),
        PillTab(NookIcons.Phone, stringResource(R.string.tab_calls)),
        PillTab(NookIcons.User, stringResource(R.string.tab_profile)),
    )

    // The dock floats over the lists, so they pad their bottom by its measured height. It is taller with
    // 3-button navigation (e.g. in landscape), so a fixed value would leave the last row hidden behind it.
    val density = LocalDensity.current
    var dockHeight by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(MinDockSpace) }
    val trackDock = Modifier.onSizeChanged { dockHeight = with(density) { it.height.toDp() } }
    val listBottom = maxOf(dockHeight, MinDockSpace) + 12.dp

    BoxWithConstraints(Modifier.fillMaxSize().background(Nook.Ink)) {
        val wide = maxWidth >= 720.dp
        val listPaneWidth = (maxWidth * 0.38f).coerceIn(340.dp, 440.dp)
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(listPaneWidth).fillMaxHeight()) {
                    TabPane(tab, app, repository, inboxVm, inbox, openChatId, listBottom, Modifier.fillMaxSize().statusBarsPadding())
                    NavDock(tabs, tab, app::selectTab, Modifier.align(Alignment.BottomCenter).then(trackDock))
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(Nook.Line))
                AnimatedContent(
                    targetState = openChatId,
                    transitionSpec = { (fadeIn(tween(320)) + slideInHorizontally { it / 10 }) togetherWith fadeOut(tween(160)) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    label = "pane",
                ) { id ->
                    if (id == null) {
                        EmptyChatPane(Modifier.fillMaxSize())
                    } else {
                        ChatPane(id, app, repository, showBack = false)
                    }
                }
            }
        } else {
            TabPane(tab, app, repository, inboxVm, inbox, openChatId, listBottom, Modifier.fillMaxSize().statusBarsPadding())
            NavDock(tabs, tab, app::selectTab, Modifier.align(Alignment.BottomCenter).then(trackDock))
            // AnimatedContent keeps the old content during the exit animation, so the chat slides out smoothly.
            AnimatedContent(
                targetState = openChatId,
                transitionSpec = {
                    if (targetState != null) {
                        slideInHorizontally(tween(480, easing = Nook.EaseOutExpo)) { it } + fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                    } else {
                        fadeIn(tween(1)) togetherWith slideOutHorizontally(tween(380, easing = Nook.EaseOutExpo)) { it } + fadeOut(tween(300))
                    }
                },
                label = "chatOverlay",
            ) { id ->
                if (id != null) ChatPane(id, app, repository, showBack = true) else Box(Modifier.fillMaxSize())
            }
        }
    }
}


@Composable
private fun ChatPane(id: String, app: AppViewModel, repository: ChatRepository, showBack: Boolean) {
    val media = vn.ltdd.nook.ui.LocalAppServices.current.attachments
    val vm: ChatViewModel = viewModel(key = "chat-$id") { ChatViewModel(repository, id, media) }
    ChatScreen(
        viewModel = vm,
        showBack = showBack,
        onBack = app::closeChat,
        onCall = { video -> app.startCall(id, video) },
        onOpenMembers = { app.navigate(Screen.GroupMembers(id)) },
    )
}

@Composable
private fun NavDock(tabs: List<PillTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Nook.Ink.copy(alpha = 0.92f))))
            .navigationBarsPadding()
            .padding(top = 28.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassPillNav(tabs, selected, onSelect)
    }
}

/** Space under the lists before the dock has been measured. */
private val MinDockSpace: Dp = 120.dp

@Composable
private fun TabPane(
    tab: Int,
    app: AppViewModel,
    repository: ChatRepository,
    inboxVm: InboxViewModel,
    inbox: InboxState,
    openChatId: String?,
    bottomPadding: Dp,
    modifier: Modifier,
) {
    val users by repository.users.collectAsStateWithLifecycle()
    val calls by repository.calls.collectAsStateWithLifecycle()
    val callFilter by app.callFilter.collectAsStateWithLifecycle()
    val conversations by repository.conversations.collectAsStateWithLifecycle()
    val me by repository.currentUser.collectAsStateWithLifecycle()

    AnimatedContent(
        targetState = tab,
        transitionSpec = { fadeIn(tween(280)) togetherWith fadeOut(tween(140)) },
        modifier = modifier,
        label = "tabs",
    ) { t ->
        when (t) {
            0 -> InboxTab(
                state = inbox,
                selectedId = openChatId,
                onQuery = inboxVm::onQuery,
                onOpen = app::openChat,
                onOpenPerson = { app.openDirect(it.id) },
                onNewChat = { app.navigate(Screen.NewChat) },
                onNewGroup = { app.navigate(Screen.NewGroup) },
                bottomPadding = bottomPadding,
                onTogglePin = inboxVm::togglePin,
            )
            1 -> FriendsTab(
                viewModel = viewModel { FriendsViewModel(repository) },
                onOpenPerson = { app.openDirect(it.id) },
                onFind = { app.navigate(Screen.NewChat) },
                bottomPadding = bottomPadding,
            )
            2 -> CallsTab(
                calls = calls,
                filter = callFilter,
                onFilter = app::filterCalls,
                conversations = conversations,
                users = users,
                meId = me?.id ?: "me",
                onOpenChat = app::openChat,
                onCall = app::startCall,
                bottomPadding = bottomPadding,
            )
            else -> {
                val prefs = vn.ltdd.nook.ui.LocalAppServices.current.notifications
                val notificationsOn by (prefs?.enabled ?: kotlinx.coroutines.flow.MutableStateFlow(true)).collectAsStateWithLifecycle()
                val updates = vn.ltdd.nook.ui.LocalAppServices.current.updates
                val update = updates?.state?.collectAsStateWithLifecycle()?.value
                val ctx = androidx.compose.ui.platform.LocalContext.current
                // Re-checked every time the screen resumes (the user may come back from Settings).
                var backgroundAllowed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
                androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                    backgroundAllowed = vn.ltdd.nook.notify.isIgnoringBatteryOptimizations(ctx)
                    onPauseOrDispose {}
                }
                ProfileTab(
                    me = me,
                    onEdit = { app.navigate(Screen.EditProfile) },
                    onSignOut = repository::signOut,
                    bottomPadding = bottomPadding,
                    notificationsEnabled = notificationsOn,
                    onNotificationsChange = { prefs?.setEnabled(it) },
                    onChangePassword = repository::changePassword,
                    backgroundAllowed = backgroundAllowed,
                    onAllowBackground = { vn.ltdd.nook.notify.requestBackgroundRun(ctx) },
                    update = update,
                    onUpdate = { updates?.next() },
                )
            }
        }
    }
}
