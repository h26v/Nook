package vn.ltdd.nook.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.R
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.AvatarStack
import vn.ltdd.nook.ui.components.GradientArt
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.hueColor
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

data class CallUiState(
    val connected: Boolean = false,
    val seconds: Int = 0,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val cameraOn: Boolean = true,
)

/**
 * Call UI (the creative feature). The real connection will use WebRTC with signaling over
 * the back end's WebSocket; this build simulates ringing then connecting to build and demo the UI.
 * The timer lives in the ViewModel, so rotation does not reset the call duration.
 */
class CallViewModel(private val repository: ChatRepository, val conversationId: String, val video: Boolean) : ViewModel() {
    private val _state = MutableStateFlow(CallUiState(cameraOn = video))
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private val ticker = viewModelScope.launch {
        delay(2600)
        _state.update { it.copy(connected = true) }
        while (true) {
            delay(1000)
            _state.update { it.copy(seconds = it.seconds + 1) }
        }
    }

    fun toggleMute() = _state.update { it.copy(muted = !it.muted) }
    fun toggleSpeaker() = _state.update { it.copy(speaker = !it.speaker) }
    fun toggleCamera() = _state.update { it.copy(cameraOn = !it.cameraOn) }

    fun end() {
        ticker.cancel()
        repository.logCall(conversationId, video, _state.value.seconds)
    }
}

@Composable
fun CallScreen(viewModel: CallViewModel, repository: ChatRepository, onEnd: () -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val conversations by repository.conversations.collectAsStateWithLifecycle()
    val users by repository.users.collectAsStateWithLifecycle()
    val me by repository.currentUser.collectAsStateWithLifecycle()
    val conv = conversations.firstOrNull { it.id == viewModel.conversationId } ?: return
    val meId = me?.id ?: "me"
    val members = conv.members(users, meId)
    val showVideo = viewModel.video && ui.connected
    val hangUp = {
        viewModel.end()
        onEnd()
    }
    BackHandler(onBack = hangUp)

    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        if (showVideo) {
            // The other person's (simulated) video fills the screen.
            GradientArt(conv.hue, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
        } else {
            MeshBackground(
                Modifier.fillMaxSize(),
                colors = listOf(hueColor(conv.hue), hueColor(conv.hue + 60f), Nook.Iris),
                intensity = 0.6f,
            )
        }

        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!showVideo) {
                    Spacer(Modifier.weight(if (wide) 0.3f else 0.6f))
                    RingingAvatar(members, conv.isGroup, ringing = !ui.connected, size = if (wide) 96.dp else 132.dp)
                    Spacer(Modifier.height(if (wide) 16.dp else 28.dp))
                }
                Text(
                    conv.title(users, meId),
                    style = if (wide || showVideo) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
                    color = Nook.Bone,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
                Spacer(Modifier.height(8.dp))
                AnimatedContent(ui.connected, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "callStatus") { connected ->
                    Text(
                        if (connected) Format.duration(ui.seconds) else stringResource(R.string.calling) + "...",
                        style = MaterialTheme.typography.titleMedium,
                        color = Nook.Bone.copy(alpha = 0.7f),
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(Color.Black.copy(alpha = 0.35f))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(percent = 50))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CallButton(if (ui.muted) NookIcons.MicOff else NookIcons.Mic, stringResource(R.string.call_mute), ui.muted, viewModel::toggleMute)
                    CallButton(NookIcons.Speaker, stringResource(R.string.call_speaker), ui.speaker, viewModel::toggleSpeaker)
                    if (viewModel.video) CallButton(NookIcons.Video, stringResource(R.string.call_camera), !ui.cameraOn, viewModel::toggleCamera)
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Nook.Danger)
                            .pressable(onClick = hangUp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(NookIcons.PhoneEnd, stringResource(R.string.call_end), tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            // Self view sits bottom-right, just above the controls, so it never covers the name.
            AnimatedVisibility(
                visible = viewModel.video && ui.cameraOn,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 128.dp),
            ) {
                Box(
                    Modifier
                        .size(if (wide) 150.dp else 104.dp, if (wide) 104.dp else 150.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(22.dp)),
                ) {
                    GradientArt(me?.hue ?: 20f, Modifier.fillMaxSize())
                    Avatar(me, 40.dp, Modifier.align(Alignment.Center), showPresence = false)
                }
            }
        }
    }
}

@Composable
private fun RingingAvatar(members: List<vn.ltdd.nook.data.User>, group: Boolean, ringing: Boolean, size: androidx.compose.ui.unit.Dp) {
    val t = rememberInfiniteTransition(label = "ring")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Box(contentAlignment = Alignment.Center) {
        if (ringing) {
            repeat(3) { i ->
                val local = (p + i / 3f) % 1f
                Box(
                    Modifier
                        .size(size)
                        .graphicsLayer {
                            val s = 1f + local * 0.9f
                            scaleX = s
                            scaleY = s
                            alpha = (1f - local) * 0.35f
                        }
                        .clip(CircleShape)
                        .border(1.5.dp, Nook.Bone, CircleShape),
                )
            }
        }
        if (group) AvatarStack(members, size * 0.62f, max = 3, ring = Color.Transparent) else Avatar(members.firstOrNull(), size, showPresence = false)
    }
}

@Composable
private fun CallButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (active) Nook.Bone else Color.White.copy(alpha = 0.12f), label = "callBtn")
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(bg).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (active) Nook.Ink else Nook.Bone, modifier = Modifier.size(24.dp))
    }
}
