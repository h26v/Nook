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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.ln
import vn.ltdd.nook.R
import vn.ltdd.nook.call.CallEngine
import vn.ltdd.nook.call.VideoSurfaces
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.AvatarStack
import vn.ltdd.nook.ui.components.GradientArt
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.hueColor
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

@Composable
fun CallScreen(viewModel: BaseCallViewModel, repository: ChatRepository, group: Boolean, onEnd: () -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val conversations by repository.conversations.collectAsStateWithLifecycle()
    val users by repository.users.collectAsStateWithLifecycle()
    val me by repository.currentUser.collectAsStateWithLifecycle()
    // A call can ring before its conversation has been loaded (a group we were just added to).
    val conv = conversations.firstOrNull { it.id == viewModel.conversationId }
    val meId = me?.id ?: "me"
    val caller = viewModel.callerId?.let { users[it] }
    val members = conv?.members(users, meId) ?: listOfNotNull(caller)
    val title = conv?.title(users, meId) ?: caller?.name.orEmpty()
    val hue = conv?.hue ?: caller?.hue ?: 20f
    val surfaces = viewModel.videoSurfaces
    val realRemoteVideo = surfaces != null && ui.remoteVideo
    val showGrid = group && (ui.phase == CallPhase.Connecting || ui.connected)
    val showVideo = !group && ui.video && ui.connected
    val incoming = ui.phase == CallPhase.Incoming
    // Navigation happens only here, so a hang-up from either side leaves the screen exactly once.
    val context = LocalContext.current
    val fullText = stringResource(R.string.call_full)
    LaunchedEffect(ui.phase) {
        if (viewModel.consumeEnded()) {
            if (ui.full) Toast.makeText(context, fullText, Toast.LENGTH_LONG).show()
            onEnd()
        }
    }
    val hangUp = { viewModel.end() }
    BackHandler(onBack = hangUp)

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Calling with the camera refused is fine; the others just do not see us.
        viewModel.onPermissions(granted = result[Manifest.permission.RECORD_AUDIO] == true, camera = result[Manifest.permission.CAMERA] == true)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.toggleCamera()
    }
    val toggleCamera = {
        val missing = surfaces != null && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        if (!ui.cameraOn && missing) askCamera.launch(Manifest.permission.CAMERA) else viewModel.toggleCamera()
    }
    LaunchedEffect(ui.needsPermissions) {
        if (ui.needsPermissions) {
            val perms = if (ui.video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA) else arrayOf(Manifest.permission.RECORD_AUDIO)
            askPermissions.launch(perms)
        }
    }

    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        if (showVideo) {
            // The other person's video fills the screen (generated art when simulated or before frames arrive).
            GradientArt(hue, Modifier.fillMaxSize())
            if (realRemoteVideo) VideoView(surfaces!!, CallEngine.ONLY_PEER, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.3f to Color.Transparent, 0.75f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f))))
        } else {
            MeshBackground(
                Modifier.fillMaxSize(),
                colors = listOf(hueColor(hue), hueColor(hue + 60f), Nook.Iris),
                intensity = 0.6f,
            )
        }

        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!showVideo && !showGrid) {
                    Spacer(Modifier.weight(if (wide) 0.3f else 0.6f))
                    RingingAvatar(members, group, ringing = !ui.connected && ui.phase != CallPhase.Ended, size = if (wide) 96.dp else 132.dp)
                    Spacer(Modifier.height(if (wide) 16.dp else 28.dp))
                }
                Text(
                    title,
                    style = if (wide || showVideo || showGrid) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
                    color = Nook.Bone,
                    textAlign = TextAlign.Center,
                    maxLines = if (showGrid) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(if (showGrid) 2.dp else 8.dp))
                if (group && incoming && caller != null) {
                    Text(stringResource(R.string.call_group_from, caller.name), style = MaterialTheme.typography.titleMedium, color = Nook.Bone)
                    Spacer(Modifier.height(4.dp))
                }
                AnimatedContent(ui.phase, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "callStatus") { phase ->
                    Text(
                        when (phase) {
                            CallPhase.Connected -> Format.duration(ui.seconds)
                            CallPhase.Incoming -> stringResource(if (ui.video) R.string.call_incoming_video else R.string.call_incoming_voice)
                            CallPhase.Connecting -> stringResource(R.string.call_connecting) + "..."
                            CallPhase.Ended -> stringResource(R.string.call_ended)
                            CallPhase.Calling -> stringResource(R.string.calling) + "..."
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Nook.Bone.copy(alpha = 0.7f),
                    )
                }
                if (showGrid) {
                    if (ui.connected && ui.participants.isEmpty()) {
                        Text(stringResource(R.string.call_waiting), style = MaterialTheme.typography.bodyMedium, color = Nook.Bone.copy(alpha = 0.7f))
                    }
                    CallGrid(
                        count = ui.participants.size + 1,
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = if (wide) 8.dp else 16.dp),
                    ) { i, modifier ->
                        val other = ui.participants.getOrNull(i)
                        // Keyed by person, so someone leaving does not hand their video view to the next one.
                        key(other?.userId) {
                            if (other != null) {
                                ParticipantTile(users[other.userId], other, surfaces, modifier)
                            } else {
                                SelfTile(me, ui, surfaces, viewModel::switchCamera, modifier)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (incoming) {
                    IncomingControls(onAccept = viewModel::accept, onDecline = viewModel::decline)
                    Spacer(Modifier.height(8.dp))
                    return@Column
                }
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
                    if (ui.video) CallButton(NookIcons.Video, stringResource(R.string.call_camera), !ui.cameraOn, toggleCamera)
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
                visible = ui.video && ui.cameraOn && !incoming && !showGrid,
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
                    if (surfaces != null && ui.localVideo) VideoView(surfaces, peerId = null, Modifier.fillMaxSize())
                    if (ui.canSwitchCamera) SwitchCameraButton(viewModel::switchCamera, Modifier.align(Alignment.BottomEnd))
                }
            }
        }
    }
}

/** How many of [count] tiles go side by side so that they come out as square as possible, with few gaps. */
internal fun callGridColumns(count: Int, width: Float, height: Float): Int = (1..count.coerceAtLeast(1)).minBy { columns ->
    val rows = (count + columns - 1) / columns
    abs(ln((width / columns) / (height / rows))) + 0.25f * (rows * columns - count)
}

/** Tiles that share the space evenly; a last row that is not full stretches. */
@Composable
private fun CallGrid(count: Int, modifier: Modifier, tile: @Composable (index: Int, modifier: Modifier) -> Unit) {
    BoxWithConstraints(modifier) {
        val columns = callGridColumns(count, maxWidth.value, maxHeight.value.coerceAtLeast(1f))
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (0 until count).chunked(columns).forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { i -> tile(i, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }
}

@Composable
private fun ParticipantTile(user: User?, participant: CallParticipant, surfaces: VideoSurfaces?, modifier: Modifier) {
    CallTile(user, user?.name.orEmpty(), if (participant.connected) null else stringResource(R.string.call_connecting) + "...", modifier) {
        if (participant.video) {
            // Without an engine the call is simulated and the art stands in for a picture.
            if (surfaces != null) VideoView(surfaces, participant.userId, Modifier.fillMaxSize()) else GradientArt((user?.hue ?: 20f) + 40f, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SelfTile(me: User?, ui: CallUiState, surfaces: VideoSurfaces?, onSwitchCamera: () -> Unit, modifier: Modifier) {
    val picture = ui.video && ui.cameraOn
    CallTile(me, stringResource(R.string.call_you), status = null, modifier) {
        if (picture && surfaces != null && ui.localVideo) VideoView(surfaces, peerId = null, Modifier.fillMaxSize())
        if (picture && surfaces == null) GradientArt((me?.hue ?: 20f) + 40f, Modifier.fillMaxSize())
        if (picture && ui.canSwitchCamera) SwitchCameraButton(onSwitchCamera, Modifier.align(Alignment.BottomEnd))
    }
}

/** One person in a group call: their avatar, covered by [video] when there is any, and their name. */
@Composable
private fun CallTile(user: User?, name: String, status: String?, modifier: Modifier, video: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.clip(shape).background(Color.Black.copy(alpha = 0.35f)).border(1.dp, Color.White.copy(alpha = 0.12f), shape)) {
        Avatar(user, 64.dp, Modifier.align(Alignment.Center), showPresence = false)
        video()
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(name, style = MaterialTheme.typography.labelLarge, color = Nook.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(status, style = MaterialTheme.typography.bodySmall, color = Nook.Bone.copy(alpha = 0.7f), maxLines = 1)
        }
    }
}

@Composable
private fun SwitchCameraButton(onClick: () -> Unit, modifier: Modifier) {
    IconCircle(
        NookIcons.SwitchCamera,
        stringResource(R.string.switch_camera),
        onClick,
        size = 40.dp,
        background = Color.Black.copy(alpha = 0.45f),
        modifier = modifier.padding(6.dp),
    )
}

/** Hosts a WebRTC renderer for [peerId], or for our own camera when null. The view is released when it leaves the screen (rotation creates a new one). */
@Composable
private fun VideoView(surfaces: VideoSurfaces, peerId: String?, modifier: Modifier) {
    AndroidView(
        factory = { context -> surfaces.createView(context, peerId) },
        onRelease = { view -> surfaces.releaseView(view) },
        modifier = modifier,
    )
}

@Composable
private fun IncomingControls(onAccept: () -> Unit, onDecline: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(56.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundAction(NookIcons.PhoneEnd, stringResource(R.string.call_decline), Nook.Danger, onDecline)
        RoundAction(NookIcons.Phone, stringResource(R.string.call_accept), Nook.Sea, onAccept)
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(color).pressable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = Nook.Bone)
    }
}

@Composable
private fun RingingAvatar(members: List<User>, group: Boolean, ringing: Boolean, size: androidx.compose.ui.unit.Dp) {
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
