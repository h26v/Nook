package vn.ltdd.nook.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import vn.ltdd.nook.R
import vn.ltdd.nook.ui.LocalAppServices
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.MessageStatus
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.EmojiPanel
import vn.ltdd.nook.ui.components.GradientArt
import vn.ltdd.nook.ui.components.GroupAvatar
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.deleteBackward
import vn.ltdd.nook.ui.components.insert
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.rememberPhotosPicker
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

@OptIn(ExperimentalLayoutApi::class) // WindowInsets.isImeVisible
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    showBack: Boolean,
    onBack: () -> Unit,
    onCall: (video: Boolean) -> Unit,
    onOpenMembers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val conv = state.conversation
    val context = LocalContext.current

    // Real attachments: Photo Picker, camera, documents (SAF) and the microphone.
    val pickPhotos = rememberPhotosPicker(viewModel::sendPhotoUris)
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = cameraUri
        if (saved && uri != null) viewModel.sendPhotoUris(listOf(uri))
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.sendFileUri(it.toString()) }
    }
    val noCameraApp = stringResource(R.string.no_camera_app)
    fun launchCamera() {
        val uri = viewModel.newCameraUri() ?: return
        cameraUri = uri
        // Some devices and emulators have no app that handles IMAGE_CAPTURE.
        try {
            takePhoto.launch(Uri.parse(uri))
        } catch (_: android.content.ActivityNotFoundException) {
            cameraUri = null
            android.widget.Toast.makeText(context, noCameraApp, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.toggleRecording()
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera()
    }
    fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val real = viewModel.hasRealMedia
    val onPhoto = { if (real) pickPhotos() else viewModel.sendPhoto() }
    val onCamera = {
        when {
            !real -> viewModel.sendPhoto()
            has(Manifest.permission.CAMERA) -> launchCamera()
            else -> askCamera.launch(Manifest.permission.CAMERA)
        }
    }
    val onFile = { if (real) pickFile.launch(arrayOf("*/*")) else viewModel.sendFile() }
    val onVoice = {
        if (!real || recording != null || has(Manifest.permission.RECORD_AUDIO)) viewModel.toggleRecording() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    val listState = rememberLazyListState()
    var trayOpen by rememberSaveable { mutableStateOf(false) }

    // The view model keeps the text; the cursor lives here, because an emoji goes in where the cursor is.
    // Not saveable: one- and two-pane layouts would each bring back their own, older text after a rotation.
    var input by remember(viewModel) {
        mutableStateOf(TextFieldValue(draft, TextRange(draft.length)))
    }
    fun onInput(value: TextFieldValue) {
        val changed = value.text != input.text
        input = value
        if (changed) viewModel.onDraft(value.text)
    }

    // The emoji panel takes the keyboard's place: opening one closes the other.
    var emojiOpen by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    val keyboardVisible = WindowInsets.isImeVisible
    LaunchedEffect(keyboardVisible) { if (keyboardVisible) emojiOpen = false }
    BackHandler(enabled = emojiOpen) { emojiOpen = false }
    var viewingPhoto by rememberSaveable { mutableStateOf<String?>(null) }

    // Long-pressing a message opens its menu; what cannot be undone is confirmed first.
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirming by rememberSaveable { mutableStateOf<Pair<String, MessageAction>?>(null) }
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    BackHandler(enabled = editing != null) { viewModel.cancelEdit() }
    LaunchedEffect(editing?.id) {
        val text = viewModel.draft.value
        if (input.text != text) input = TextFieldValue(text, TextRange(text.length))
        if (editing != null) {
            emojiOpen = false
            inputFocus.requestFocus()
            keyboard?.show()
        }
    }
    val networkError = stringResource(R.string.error_network)
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { android.widget.Toast.makeText(context, networkError, android.widget.Toast.LENGTH_SHORT).show() }
    }

    // Reversed list (newest at index 0) keeps the view anchored to the bottom like a real chat app.
    val reversed = remember(state.timeline) { state.timeline.asReversed() }
    // Messages already present when the screen opens skip the entrance animation.
    val initialIds = remember(viewModel.conversationId) { mutableStateOf<Set<String>?>(null) }
    if (initialIds.value == null && state.messages.isNotEmpty()) initialIds.value = state.messages.map { it.id }.toSet()

    LaunchedEffect(state.timeline.size, conv?.typingUserId) {
        viewModel.markRead()
        if (listState.firstVisibleItemIndex <= 2) listState.animateScrollToItem(0)
    }

    Box(modifier.fillMaxSize().background(Nook.Ink)) {
        // Very soft glow in the conversation's color at the top.
        Canvas(Modifier.fillMaxWidth().height(260.dp)) {
            drawRect(
                Brush.radialGradient(
                    listOf(vn.ltdd.nook.ui.components.hueColor(conv?.hue ?: 20f).copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.15f, 0f),
                    // Radius equals the canvas height so the glow fades out before the bottom edge instead of clipping.
                    radius = size.height,
                ),
            )
        }
        Column(Modifier.fillMaxSize().imePadding()) {
            ChatHeader(state, showBack, onBack, onCall, onOpenMembers)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val bubbleMax = (maxWidth * 0.76f).coerceAtMost(520.dp)
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    if (conv?.typingUserId != null) {
                        item(key = "typing") {
                            TypingBubble(state.users[conv.typingUserId], conv.isGroup, Modifier.animateItem())
                        }
                    }
                    itemsIndexed(reversed, key = { _, entry -> entry.key }) { i, entry ->
                        val startsDay = reversed.getOrNull(i + 1)?.let { !sameDay(it.at, entry.at) } ?: true
                        if (entry is TimelineItem.Called) {
                            Column(Modifier.animateItem()) {
                                if (startsDay) DayDivider(entry.at)
                                CallEntry(entry.call, onCall, bubbleMax)
                            }
                            return@itemsIndexed
                        }
                        val m = (entry as TimelineItem.Sent).message
                        val newer = (reversed.getOrNull(i - 1) as? TimelineItem.Sent)?.message
                        val older = (reversed.getOrNull(i + 1) as? TimelineItem.Sent)?.message
                        val mine = m.senderId == state.meId
                        val firstOfGroup = older?.senderId != m.senderId || m.sentAt - older.sentAt > 10 * 60_000
                        val lastOfGroup = newer?.senderId != m.senderId || newer.sentAt - m.sentAt > 10 * 60_000
                        val isLatestMine = mine && state.messages.lastOrNull { it.senderId == state.meId }?.id == m.id
                        Column(Modifier.animateItem()) {
                            if (startsDay) DayDivider(m.sentAt)
                            MessageRow(
                                message = m,
                                sender = state.users[m.senderId],
                                mine = mine,
                                showSender = conv?.isGroup == true && !mine && firstOfGroup,
                                showAvatar = conv?.isGroup == true && !mine && lastOfGroup,
                                isGroup = conv?.isGroup == true,
                                firstOfGroup = firstOfGroup,
                                lastOfGroup = lastOfGroup,
                                animateIn = initialIds.value?.contains(m.id) == false,
                                maxWidth = bubbleMax,
                                onOpenPhoto = { viewingPhoto = it },
                                onMenu = { if (m.actionsFor(state.meId).isNotEmpty()) menuFor = m.id },
                            )
                            // A failed message always shows its status, with a way to send it again.
                            if (isLatestMine || (mine && m.status == MessageStatus.Failed)) {
                                StatusLine(m.status, onRetry = { viewModel.retry(m.id) })
                            }
                        }
                    }
                    if (state.timeline.isEmpty() && conv != null) {
                        item(key = "empty") {
                            Text(
                                stringResource(R.string.chat_empty, conv.title(state.users, state.meId)),
                                style = MaterialTheme.typography.bodyLarge,
                                color = Nook.Mist,
                                modifier = Modifier.padding(32.dp),
                            )
                        }
                    }
                }
            }
            Composer(
                input = input,
                onInput = ::onInput,
                focus = inputFocus,
                emojiOpen = emojiOpen,
                onToggleEmoji = {
                    trayOpen = false
                    if (emojiOpen) {
                        emojiOpen = false
                        inputFocus.requestFocus()
                        keyboard?.show()
                    } else {
                        keyboard?.hide()
                        emojiOpen = true
                    }
                },
                trayOpen = trayOpen,
                onToggleTray = { trayOpen = !trayOpen; emojiOpen = false },
                onSend = {
                    // After an edit the composer gets back what was in it before, see above.
                    val isNew = editing == null
                    viewModel.sendText()
                    if (isNew) input = TextFieldValue()
                },
                onPhoto = { onPhoto(); trayOpen = false },
                onCamera = { onCamera(); trayOpen = false },
                onFile = { onFile(); trayOpen = false },
                onVoice = { onVoice(); trayOpen = false; emojiOpen = false },
                recordingSeconds = recording,
                onCancelRecording = viewModel::cancelRecording,
                editing = editing != null,
                onCancelEdit = viewModel::cancelEdit,
            )
        }
    }
    viewingPhoto?.let { url -> PhotoViewer(url, onClose = { viewingPhoto = null }) }
    state.messages.firstOrNull { it.id == menuFor }?.let { message ->
        MessageMenu(
            message.actionsFor(state.meId),
            onAction = { action -> if (action == MessageAction.Edit) viewModel.startEdit(message) else confirming = message.id to action },
            onClose = { menuFor = null },
        )
    }
    confirming?.let { (id, action) ->
        val recall = action == MessageAction.Recall
        ConfirmDialog(
            title = stringResource(if (recall) R.string.recall_title else R.string.delete_message_title),
            body = stringResource(if (recall) R.string.recall_body else R.string.delete_message_body),
            action = stringResource(if (recall) R.string.message_recall else R.string.message_delete),
            onConfirm = { if (recall) viewModel.recall(id) else viewModel.delete(id) },
            onClose = { confirming = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class) // ModalBottomSheet
@Composable
private fun MessageMenu(actions: List<MessageAction>, onAction: (MessageAction) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Nook.Ink2) {
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
            actions.forEach { action ->
                val (icon, label, color) = when (action) {
                    MessageAction.Edit -> Triple(NookIcons.Edit, R.string.message_edit, Nook.Bone)
                    MessageAction.Recall -> Triple(NookIcons.Undo, R.string.message_recall, Nook.Danger)
                    MessageAction.Delete -> Triple(NookIcons.Trash, R.string.message_delete, Nook.Danger)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .pressable { onClose(); onAction(action) }
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = color)
                }
            }
        }
    }
}

private fun sameDay(a: Long, b: Long): Boolean = Format.dayKey(a) == Format.dayKey(b)

/** Full-screen photo: pinch to zoom, drag to pan, tap or Back to close. */
@Composable
private fun PhotoViewer(url: String, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transform = androidx.compose.foundation.gestures.rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 5f)
            offset = if (scale == 1f) Offset.Zero else offset + pan
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) }
                .transformable(transform),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            )
            IconCircle(
                NookIcons.Close,
                stringResource(R.string.cancel),
                onClose,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(14.dp),
            )
        }
    }
}

@Composable
private fun ChatHeader(state: ChatState, showBack: Boolean, onBack: () -> Unit, onCall: (Boolean) -> Unit, onOpenMembers: () -> Unit) {
    val conv = state.conversation ?: return
    val members = conv.members(state.users, state.meId)
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            IconCircle(NookIcons.ArrowLeft, stringResource(R.string.back), onBack)
            Spacer(Modifier.width(10.dp))
        }
        // Tapping a group's name opens its page: name, photo, members.
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(22.dp))
                .then(if (conv.isGroup) Modifier.pressable(onClick = onOpenMembers) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (conv.isGroup) GroupAvatar(members, 44.dp, photoUrl = conv.avatarUrl) else Avatar(members.firstOrNull(), 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(conv.title(state.users, state.meId), style = MaterialTheme.typography.titleMedium, color = Nook.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedContent(
                    conv.typingUserId,
                    transitionSpec = { fadeIn(tween(220, delayMillis = 90)) togetherWith fadeOut(tween(90)) },
                    label = "status",
                ) { typing ->
                    when {
                        typing != null -> TypingLabel()
                        conv.isGroup -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.members, conv.memberIds.size, conv.memberIds.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = Nook.Mist,
                                maxLines = 1,
                            )
                            Icon(NookIcons.ChevronRight, stringResource(R.string.group_info), tint = Nook.Mist, modifier = Modifier.size(14.dp))
                        }
                        else -> {
                            val online = members.firstOrNull()?.online == true
                            Text(
                                stringResource(if (online) R.string.online else R.string.offline),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (online) Nook.Sea else Nook.Mist,
                            )
                        }
                    }
                }
            }
        }
        IconCircle(NookIcons.Phone, stringResource(R.string.voice_call), { onCall(false) }, size = 42.dp)
        Spacer(Modifier.width(8.dp))
        IconCircle(NookIcons.Video, stringResource(R.string.video_call), { onCall(true) }, size = 42.dp)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Nook.Line.copy(alpha = 0.6f)))
}

@Composable
private fun DayDivider(at: Long) {
    val label = Format.dayLabel(at, stringResource(R.string.today), stringResource(R.string.yesterday))
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Nook.Mist,
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(Nook.Ink2)
                .border(1.dp, Nook.Line, RoundedCornerShape(percent = 50))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun StatusLine(status: MessageStatus, onRetry: () -> Unit) {
    val failed = status == MessageStatus.Failed
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, end = 4.dp)
            .then(if (failed) Modifier.pressable(onClick = onRetry) else Modifier),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (icon, label, color) = when (status) {
            MessageStatus.Sending -> Triple(NookIcons.Check, R.string.sending, Nook.Mist)
            MessageStatus.Sent -> Triple(NookIcons.Check, R.string.sent, Nook.Mist)
            MessageStatus.Seen -> Triple(NookIcons.CheckDouble, R.string.seen, Nook.Sea)
            MessageStatus.Failed -> Triple(NookIcons.Close, R.string.not_sent_retry, Nook.Danger)
        }
        AnimatedContent(Triple(icon, label, color), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "statusLine") { (ic, lb, col) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(ic, null, tint = col, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(lb), style = MaterialTheme.typography.labelSmall, color = col)
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: Message,
    sender: User?,
    mine: Boolean,
    showSender: Boolean,
    showAvatar: Boolean,
    isGroup: Boolean,
    firstOfGroup: Boolean,
    lastOfGroup: Boolean,
    animateIn: Boolean,
    maxWidth: androidx.compose.ui.unit.Dp,
    onOpenPhoto: (String) -> Unit,
    onMenu: () -> Unit,
) {
    // New messages spring out from the sender's corner.
    val anim = remember(message.id) { Animatable(if (animateIn) 0f else 1f) }
    LaunchedEffect(message.id) { if (anim.value < 1f) anim.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 380f)) }

    val big = 22.dp
    val small = 6.dp
    val shape = if (mine) {
        RoundedCornerShape(big, if (firstOfGroup) big else small, small, big)
    } else {
        RoundedCornerShape(if (firstOfGroup) big else small, big, big, small)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = if (firstOfGroup) 10.dp else 2.dp)
            .graphicsLayer {
                alpha = anim.value
                val s = 0.82f + 0.18f * anim.value
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(if (mine) 1f else 0f, 1f)
                translationY = (1f - anim.value) * 30f
            },
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (isGroup && !mine) {
            Box(Modifier.width(36.dp)) { if (showAvatar) Avatar(sender, 28.dp, showPresence = false) }
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = maxWidth)) {
            if (showSender) {
                Text(
                    sender?.shortName.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = vn.ltdd.nook.ui.components.hueColor(sender?.hue ?: 0f, 0.45f, 1f),
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                )
            }
            when (val body = message.body) {
                is MessageBody.Text -> TextBubble(body.text, message.sentAt, message.edited, mine, shape, onMenu)
                is MessageBody.Photo -> PhotoBubble(body, message.sentAt, shape, maxWidth, onOpenPhoto, onMenu)
                is MessageBody.FileDoc -> FileBubble(body, mine, shape, onMenu)
                is MessageBody.Voice -> VoiceBubble(body, message.id, mine, shape, onMenu)
                MessageBody.Recalled -> RecalledBubble(message.sentAt, shape, onMenu)
            }
        }
    }
}

@Composable
private fun RecalledBubble(at: Long, shape: RoundedCornerShape, onMenu: () -> Unit) {
    Row(
        Modifier
            .clip(shape)
            .border(1.dp, Nook.Line, shape)
            .pressable(onLongClick = onMenu) {}
            .padding(start = 15.dp, end = 12.dp, top = 10.dp, bottom = 9.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            stringResource(R.string.message_recalled),
            style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
            color = Nook.Mist,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Text(Format.clock(at), style = MaterialTheme.typography.labelSmall, color = Nook.Mist.copy(alpha = 0.7f))
    }
}

@Composable
private fun TextBubble(text: String, at: Long, edited: Boolean, mine: Boolean, shape: RoundedCornerShape, onMenu: () -> Unit) {
    val bg = if (mine) Nook.Bone else Nook.Ink3
    val fg = if (mine) Nook.Ink else Nook.Bone
    Row(
        Modifier
            .clip(shape)
            .background(bg)
            .pressable(onLongClick = onMenu) {}
            .padding(start = 15.dp, end = 12.dp, top = 10.dp, bottom = 9.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = fg, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        val time = if (edited) "${stringResource(R.string.message_edited)} · ${Format.clock(at)}" else Format.clock(at)
        Text(time, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.5f))
    }
}

@Composable
private fun PhotoBubble(body: MessageBody.Photo, at: Long, shape: RoundedCornerShape, maxWidth: androidx.compose.ui.unit.Dp, onOpen: (String) -> Unit, onMenu: () -> Unit) {
    val url = body.url
    Box(
        Modifier
            .width(maxWidth.coerceAtMost(250.dp))
            .aspectRatio(body.aspect)
            .clip(shape)
            .pressable(onLongClick = onMenu) { if (url != null) onOpen(url) },
    ) {
        GradientArt(body.hue, Modifier.fillMaxSize())
        // The generated art doubles as the placeholder while the real photo loads.
        if (body.url != null) {
            AsyncImage(model = body.url, contentDescription = body.caption.ifEmpty { null }, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Bottom) {
            Text(body.caption, style = MaterialTheme.typography.bodyMedium, color = Color.White, modifier = Modifier.weight(1f), maxLines = 2)
            Text(Format.clock(at), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun FileBubble(body: MessageBody.FileDoc, mine: Boolean, shape: RoundedCornerShape, onMenu: () -> Unit) {
    val bg = if (mine) Nook.Bone else Nook.Ink3
    val fg = if (mine) Nook.Ink else Nook.Bone
    val context = LocalContext.current
    Row(
        Modifier
            .widthIn(min = 220.dp)
            .clip(shape)
            .background(bg)
            .pressable(onLongClick = onMenu) {
                // Opens (downloads) the file in the browser or a viewer app.
                val url = body.url
                if (url != null) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }
            }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(if (mine) Nook.Ink else Nook.Ember.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(NookIcons.File, null, tint = if (mine) Nook.Bone else Nook.Ember, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(body.fileName, style = MaterialTheme.typography.titleSmall, color = fg, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                "${Format.fileSize(body.sizeBytes)} · ${body.fileName.substringAfterLast('.', "").uppercase()}",
                style = MaterialTheme.typography.bodySmall,
                color = fg.copy(alpha = 0.6f),
            )
        }
        Spacer(Modifier.width(12.dp))
        Icon(NookIcons.Download, null, tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun VoiceBubble(body: MessageBody.Voice, id: String, mine: Boolean, shape: RoundedCornerShape, onMenu: () -> Unit) {
    val bg = if (mine) Nook.Bone else Nook.Ink3
    val fg = if (mine) Nook.Ink else Nook.Bone
    val player = LocalAppServices.current.voicePlayer
    val voice = player?.state?.collectAsStateWithLifecycle()?.value
    // Real playback with ExoPlayer when the note has a url; otherwise (seeded demo data) a timed animation.
    val url = body.url
    val realPlayback = player != null && url != null
    var simulatedPlaying by remember { mutableStateOf(false) }
    val progressAnim = remember { Animatable(0f) }
    LaunchedEffect(simulatedPlaying) {
        if (simulatedPlaying) {
            progressAnim.snapTo(0f)
            progressAnim.animateTo(1f, tween(body.seconds * 1000, easing = LinearEasing))
            simulatedPlaying = false
            progressAnim.snapTo(0f)
        }
    }
    val isThis = realPlayback && voice?.url == url
    val playing = if (realPlayback) isThis && voice?.playing == true else simulatedPlaying
    val progressValue = if (realPlayback) (if (isThis) voice?.progress ?: 0f else 0f) else progressAnim.value
    val toggle = {
        if (player != null && url != null) player.toggle(url) else simulatedPlaying = !simulatedPlaying
    }
    // Fake waveform, stable per message id.
    val bars = remember(id) {
        val r = java.util.Random(id.hashCode().toLong())
        List(28) { 0.25f + r.nextFloat() * 0.75f }
    }
    Row(
        Modifier
            .clip(shape)
            .background(bg)
            .pressable(onLongClick = onMenu) {}
            .padding(8.dp)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(if (mine) Nook.Ink else Nook.Ember).pressable(onClick = toggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) NookIcons.Pause else NookIcons.Play, null, tint = if (mine) Nook.Bone else Nook.Ink, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Canvas(Modifier.width(140.dp).height(30.dp)) {
            val w = size.width / bars.size
            bars.forEachIndexed { i, h ->
                val played = i.toFloat() / bars.size < progressValue
                val bh = size.height * h
                drawRoundRect(
                    color = if (played) Nook.Ember else fg.copy(alpha = 0.35f),
                    topLeft = Offset(i * w + w * 0.2f, (size.height - bh) / 2),
                    size = Size(w * 0.6f, bh),
                    cornerRadius = CornerRadius(w),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(Format.duration(body.seconds), style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.7f))
    }
}

@Composable
private fun TypingBubble(user: User?, isGroup: Boolean, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "typingBubble")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "p")
    Row(modifier.padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
        if (isGroup) {
            Avatar(user, 28.dp, showPresence = false)
            Spacer(Modifier.width(8.dp))
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
                .background(Nook.Ink3)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            repeat(3) { i ->
                val phase = ((p - i * 0.18f + 1f) % 1f)
                val lift = if (phase < 0.4f) kotlin.math.sin(phase / 0.4f * Math.PI).toFloat() else 0f
                Box(
                    Modifier
                        .size(7.dp)
                        .graphicsLayer { translationY = -lift * 10f; alpha = 0.45f + 0.55f * lift }
                        .clip(CircleShape)
                        .background(Nook.Bone),
                )
            }
        }
    }
}

@Composable
private fun Composer(
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    focus: FocusRequester,
    emojiOpen: Boolean,
    onToggleEmoji: () -> Unit,
    trayOpen: Boolean,
    onToggleTray: () -> Unit,
    onSend: () -> Unit,
    onPhoto: () -> Unit,
    onCamera: () -> Unit,
    onFile: () -> Unit,
    onVoice: () -> Unit,
    recordingSeconds: Int?,
    onCancelRecording: () -> Unit,
    editing: Boolean,
    onCancelEdit: () -> Unit,
) {
    val rotation by animateFloatAsState(if (trayOpen) 45f else 0f, spring(dampingRatio = 0.6f), label = "plusRot")
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Nook.Ink.copy(alpha = 0.9f), Nook.Ink)))
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        AnimatedVisibility(trayOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TrayItem(NookIcons.Image, stringResource(R.string.attach_photo), Nook.Ember, onPhoto, Modifier.weight(1f))
                TrayItem(NookIcons.Camera, stringResource(R.string.attach_camera), Nook.Iris, onCamera, Modifier.weight(1f))
                TrayItem(NookIcons.File, stringResource(R.string.attach_file), Nook.Sea, onFile, Modifier.weight(1f))
                TrayItem(NookIcons.Mic, stringResource(R.string.attach_voice), Nook.Bone, onVoice, Modifier.weight(1f))
            }
        }
        if (recordingSeconds != null) {
            RecordingBar(recordingSeconds, onCancel = onCancelRecording, onSend = onVoice)
            return@Column
        }
        AnimatedVisibility(editing, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(NookIcons.Edit, null, tint = Nook.Ember, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.editing_message), style = MaterialTheme.typography.labelLarge, color = Nook.Bone, modifier = Modifier.weight(1f))
                IconCircle(NookIcons.Close, stringResource(R.string.cancel), onCancelEdit, size = 38.dp)
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            IconCircle(
                NookIcons.Plus,
                stringResource(R.string.attach),
                onToggleTray,
                size = 48.dp,
                modifier = Modifier.graphicsLayer { rotationZ = rotation },
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Nook.Ink2)
                    .border(1.dp, Nook.Line, RoundedCornerShape(24.dp)),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f).padding(start = 18.dp, top = 13.dp, bottom = 13.dp), contentAlignment = Alignment.CenterStart) {
                    if (input.text.isEmpty()) Text(stringResource(R.string.message_hint), style = MaterialTheme.typography.bodyLarge, color = Nook.Mist)
                    BasicTextField(
                        value = input,
                        onValueChange = onInput,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nook.Bone),
                        cursorBrush = SolidColor(Nook.Ember),
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                Box(Modifier.size(48.dp).clip(CircleShape).pressable(onClick = onToggleEmoji), contentAlignment = Alignment.Center) {
                    Icon(
                        if (emojiOpen) NookIcons.Keyboard else NookIcons.Smile,
                        stringResource(if (emojiOpen) R.string.show_keyboard else R.string.emoji),
                        tint = if (emojiOpen) Nook.Ember else Nook.Mist,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            AnimatedContent(
                input.text.isNotBlank() || editing,
                transitionSpec = { scaleIn(spring(dampingRatio = 0.55f)) + fadeIn() togetherWith scaleOut() + fadeOut() },
                label = "sendSwap",
            ) { canSend ->
                if (canSend) {
                    IconCircle(
                        if (editing) NookIcons.Check else NookIcons.Send,
                        stringResource(if (editing) R.string.save else R.string.send),
                        onSend,
                        size = 48.dp,
                        background = Nook.Ember,
                        tint = Nook.Ink,
                        bordered = false,
                    )
                } else {
                    IconCircle(NookIcons.Mic, stringResource(R.string.attach_voice), onVoice, size = 48.dp)
                }
            }
        }
        AnimatedVisibility(emojiOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            EmojiPanel(
                onPick = { onInput(input.insert(it)) },
                onBackspace = { onInput(input.deleteBackward()) },
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** Replaces the input while a voice note is being recorded: cancel, a pulsing timer, and send. */
@Composable
private fun RecordingBar(seconds: Int, onCancel: () -> Unit, onSend: () -> Unit) {
    val t = rememberInfiniteTransition(label = "rec")
    val pulse by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), androidx.compose.animation.core.RepeatMode.Reverse), label = "pulse")
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconCircle(NookIcons.Close, stringResource(R.string.recording_cancel), onCancel, size = 48.dp)
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier
                .weight(1f)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Nook.Ink2)
                .border(1.dp, Nook.Line, RoundedCornerShape(24.dp))
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).graphicsLayer { alpha = pulse }.clip(CircleShape).background(Nook.Danger))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.recording), style = MaterialTheme.typography.bodyLarge, color = Nook.Bone, modifier = Modifier.weight(1f))
            Text(Format.duration(seconds), style = MaterialTheme.typography.labelLarge, color = Nook.Mist)
        }
        Spacer(Modifier.width(8.dp))
        IconCircle(NookIcons.Send, stringResource(R.string.send), onSend, size = 48.dp, background = Nook.Ember, tint = Nook.Ink, bordered = false)
    }
}

@Composable
private fun TrayItem(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(20.dp))
            .pressable(onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Nook.Bone, maxLines = 1)
    }
}

/** Right-hand placeholder in landscape when no conversation is selected. */
@Composable
fun EmptyChatPane(modifier: Modifier = Modifier) {
    vn.ltdd.nook.ui.components.MeshBackground(modifier, intensity = 0.3f) {
        Column(
            Modifier.fillMaxSize().padding(40.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(NookIcons.Chat, null, tint = Nook.Bone.copy(alpha = 0.8f), modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.empty_pane_title), style = MaterialTheme.typography.headlineMedium, color = Nook.Bone)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.empty_pane_body), style = MaterialTheme.typography.bodyLarge, color = Nook.Mist)
        }
    }
}
