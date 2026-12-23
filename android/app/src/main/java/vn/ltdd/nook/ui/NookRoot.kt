package vn.ltdd.nook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.ui.screens.AuthScreen
import vn.ltdd.nook.ui.screens.BaseCallViewModel
import vn.ltdd.nook.ui.screens.CallScreen
import vn.ltdd.nook.ui.screens.CallViewModel
import vn.ltdd.nook.ui.screens.EditProfileScreen
import vn.ltdd.nook.ui.screens.EditProfileViewModel
import vn.ltdd.nook.ui.screens.FriendsViewModel
import vn.ltdd.nook.ui.screens.GroupCallViewModel
import vn.ltdd.nook.ui.screens.GroupMembersScreen
import vn.ltdd.nook.ui.screens.GroupMembersViewModel
import vn.ltdd.nook.ui.screens.HomeScreen
import vn.ltdd.nook.ui.screens.NewChatScreen
import vn.ltdd.nook.ui.screens.NewGroupScreen
import vn.ltdd.nook.ui.screens.PeopleViewModel
import vn.ltdd.nook.ui.screens.AuthViewModel
import vn.ltdd.nook.ui.screens.WelcomeScreen
import vn.ltdd.nook.ui.theme.Nook

@Composable
fun NookRoot(repository: ChatRepository) {
    val services = LocalAppServices.current
    val app: AppViewModel = viewModel { AppViewModel(repository, services.calls) }
    val stack by app.stack.collectAsStateWithLifecycle()
    val openChatId by app.openChatId.collectAsStateWithLifecycle()
    val tab by app.tab.collectAsStateWithLifecycle()
    val top = stack.last()

    BackHandler(enabled = stack.size > 1 || openChatId != null || tab != 0) { app.back() }

    // Opened from a message notification.
    val requestedChat by services.openChatRequests.collectAsStateWithLifecycle()
    val me by repository.currentUser.collectAsStateWithLifecycle()
    LaunchedEffect(requestedChat, me) {
        val id = requestedChat ?: return@LaunchedEffect
        if (me == null) return@LaunchedEffect
        services.openChatRequests.value = null
        app.openChat(id)
    }

    // Opened from a notification about a friend request.
    val friendsRequested by services.openFriendsRequests.collectAsStateWithLifecycle()
    LaunchedEffect(friendsRequested, me) {
        if (!friendsRequested || me == null) return@LaunchedEffect
        services.openFriendsRequests.value = false
        app.openFriends()
    }

    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        AnimatedContent(
            targetState = top,
            transitionSpec = {
                // The start screen is blank, so there is nothing to slide away from.
                if (initialState == Screen.Starting) return@AnimatedContent fadeIn(tween(240)) togetherWith ExitTransition.None
                val forward = initialState.depth() <= targetState.depth()
                val dir = if (forward) 1 else -1
                (slideInHorizontally(tween(520, easing = Nook.EaseOutExpo)) { it / 4 * dir } + fadeIn(tween(380)) + scaleIn(tween(520), initialScale = 0.98f)) togetherWith
                    (slideOutHorizontally(tween(520, easing = Nook.EaseOutExpo)) { -it / 6 * dir } + fadeOut(tween(260)))
            },
            label = "screens",
        ) { screen ->
            when (screen) {
                Screen.Starting -> StartingScreen()
                Screen.Welcome -> WelcomeScreen(
                    onCreateAccount = { app.navigate(Screen.Auth(signUp = true)) },
                    onSignIn = { app.navigate(Screen.Auth(signUp = false)) },
                )
                is Screen.Auth -> {
                    val vm: AuthViewModel = viewModel(key = "auth-${screen.signUp}") { AuthViewModel(repository, screen.signUp) }
                    AuthScreen(vm, onBack = { app.back() })
                }
                Screen.Home -> HomeScreen(app, repository)
                Screen.NewChat -> {
                    val vm: PeopleViewModel = viewModel(key = "people") { PeopleViewModel(repository) }
                    NewChatScreen(vm, viewModel { FriendsViewModel(repository) }, onBack = { app.back() }, onOpenChat = app::openChat, onNewGroup = { app.navigate(Screen.NewGroup) })
                }
                Screen.NewGroup -> {
                    val vm: PeopleViewModel = viewModel(key = "people") { PeopleViewModel(repository) }
                    NewGroupScreen(vm, onBack = { app.back() }, onCreated = app::openChat)
                }
                is Screen.GroupMembers -> {
                    val vm: GroupMembersViewModel = viewModel(key = "members-${screen.conversationId}") { GroupMembersViewModel(repository, screen.conversationId, services.attachments) }
                    // Adding takes a moment; the user may have left already.
                    GroupMembersScreen(vm, onBack = { app.back() }, onAdded = { if (app.stack.value.last() == screen) app.back() })
                }
                is Screen.Call -> {
                    val vm: BaseCallViewModel = if (screen.group) {
                        viewModel<GroupCallViewModel>(key = "call-${screen.id}") {
                            GroupCallViewModel(repository, screen.conversationId, screen.video, services.calls, screen.incomingCallId)
                        }
                    } else {
                        viewModel<CallViewModel>(key = "call-${screen.id}") {
                            CallViewModel(repository, screen.conversationId, screen.video, services.calls, screen.incomingCallId)
                        }
                    }
                    CallScreen(vm, repository, group = screen.group, onEnd = { app.back() })
                }
                Screen.EditProfile -> {
                    val vm: EditProfileViewModel = viewModel(key = "editProfile") { EditProfileViewModel(repository) }
                    val me by repository.currentUser.collectAsStateWithLifecycle()
                    EditProfileScreen(vm, me, onDone = {
                        vm.reset()
                        // Saving takes a moment; the user may have left already.
                        if (app.stack.value.last() == Screen.EditProfile) app.back()
                    })
                }
            }
        }
    }
}

/** Blank, with a spinner only when reading the session takes long (first start after an update, slow network). */
@Composable
private fun StartingScreen() {
    val slow by produceState(false) {
        delay(1_500)
        value = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (slow) CircularProgressIndicator(color = Nook.Ember)
    }
}

private fun Screen.depth(): Int = when (this) {
    Screen.Starting, Screen.Welcome -> 0
    is Screen.Auth -> 1
    Screen.Home -> 2
    Screen.NewChat, Screen.EditProfile, is Screen.GroupMembers -> 3
    Screen.NewGroup -> 4
    is Screen.Call -> 5
}
