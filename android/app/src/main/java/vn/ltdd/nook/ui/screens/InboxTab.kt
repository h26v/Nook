package vn.ltdd.nook.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.ltdd.nook.R
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.AvatarStack
import vn.ltdd.nook.ui.components.CountBadge
import vn.ltdd.nook.ui.components.GradientArt
import vn.ltdd.nook.ui.components.GroupAvatar
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.SearchPill
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.previewText
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

@Composable
fun InboxTab(
    state: InboxState,
    selectedId: String?,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onOpenPerson: (User) -> Unit,
    onNewChat: () -> Unit,
    onNewGroup: () -> Unit,
    bottomPadding: Dp,
    onTogglePin: (String) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val meId = state.me?.id ?: "me"
    // Long press on a chat opens a small menu to pin or unpin it.
    var menuFor by remember { mutableStateOf<String?>(null) }
    val pinMenu: @Composable (Conversation) -> Unit = { c ->
        PinMenu(c, expanded = menuFor == c.id, onDismiss = { menuFor = null }, onToggle = { menuFor = null; onTogglePin(c.id) })
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding),
    ) {
        item(key = "header") {
            Column(Modifier.padding(horizontal = 22.dp).padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.inbox_greeting, state.me?.shortName.orEmpty()),
                            style = MaterialTheme.typography.titleSmall,
                            color = Nook.Mist,
                        )
                        Text(stringResource(R.string.inbox_title), style = MaterialTheme.typography.headlineLarge, color = Nook.Bone)
                    }
                    IconCircle(
                        NookIcons.Plus,
                        stringResource(R.string.new_chat),
                        onNewChat,
                        size = 48.dp,
                        background = Nook.Bone,
                        tint = Nook.Ink,
                        bordered = false,
                    )
                }
                Spacer(Modifier.height(18.dp))
                SearchPill(state.query, onQuery, stringResource(R.string.search_hint))
                Spacer(Modifier.height(22.dp))
            }
        }

        if (state.searching) {
            if (state.matchedPeople.isEmpty() && state.matchedConversations.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.no_results, state.query),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Nook.Mist,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 32.dp),
                    )
                }
            }
            items(state.matchedPeople, key = { "p-${it.id}" }) { user ->
                PersonRow(user, onClick = { onOpenPerson(user) }, modifier = Modifier.animateItem())
            }
            items(state.matchedConversations, key = { "s-${it.id}" }) { c ->
                ConversationRow(c, state.users, meId, selected = c.id == selectedId, onClick = { onOpen(c.id) }, modifier = Modifier.animateItem())
            }
            return@LazyColumn
        }

        if (state.pinned.isEmpty() && state.recent.isEmpty()) {
            item(key = "emptyInbox") {
                if (state.loading) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator(color = Nook.Ember, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    }
                } else {
                    EmptyInbox(onNewChat, onNewGroup)
                }
            }
            return@LazyColumn
        }

        if (state.pinned.isNotEmpty()) {
            item(key = "pinnedLabel") {
                Text(
                    stringResource(R.string.pinned),
                    style = MaterialTheme.typography.titleMedium,
                    color = Nook.Mist,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
                )
            }
            item(key = "bento") {
                PinnedBento(state, meId, onOpen, onNewGroup, { menuFor = it }, pinMenu, Modifier.padding(horizontal = 16.dp).scrollReveal(listState, "bento"))
                Spacer(Modifier.height(28.dp))
            }
        }
        item(key = "recentLabel") {
            Text(
                stringResource(R.string.recent),
                style = MaterialTheme.typography.titleMedium,
                color = Nook.Mist,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
            )
        }
        items(state.recent, key = { it.id }) { c ->
            Box(Modifier.animateItem().scrollReveal(listState, c.id)) {
                ConversationRow(
                    c,
                    state.users,
                    meId,
                    selected = c.id == selectedId,
                    onClick = { onOpen(c.id) },
                    onLongClick = { menuFor = c.id },
                )
                pinMenu(c)
            }
        }
    }
}

@Composable
private fun PinMenu(c: Conversation, expanded: Boolean, onDismiss: () -> Unit, onToggle: () -> Unit) {
    androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, containerColor = Nook.Ink2) {
        androidx.compose.material3.DropdownMenuItem(
            text = { Text(stringResource(if (c.pinned) R.string.unpin else R.string.pin), color = Nook.Bone) },
            leadingIcon = { Icon(NookIcons.Pin, null, tint = Nook.Bone, modifier = Modifier.size(18.dp)) },
            onClick = onToggle,
        )
    }
}

/** First run, or an account nobody has messaged yet: say what to do instead of showing a bare heading. */
@Composable
private fun EmptyInbox(onNewChat: () -> Unit, onNewGroup: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.inbox_empty_title), style = MaterialTheme.typography.titleLarge, color = Nook.Bone)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.inbox_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Nook.Mist,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        vn.ltdd.nook.ui.components.NookButton(stringResource(R.string.new_chat_title), onNewChat, icon = NookIcons.Plus)
        Spacer(Modifier.height(10.dp))
        vn.ltdd.nook.ui.components.NookButton(
            stringResource(R.string.new_group),
            onNewGroup,
            tone = vn.ltdd.nook.ui.components.ButtonTone.Ghost,
            icon = NookIcons.Users,
        )
    }
}

/**
 * Pinned bento on a 2-column x 3-row grid with no gaps:
 * the large card spans 2 rows on the left (2 cells), the right column holds 2 small cards (1 + 1),
 * and the bottom row is a 2-column wide card (2). Total 2 + 1 + 1 + 2 = 6 = 2 x 3. Missing pins are
 * filled with a "new group" card, so the grid never has an empty cell.
 */
@Composable
private fun PinnedBento(
    state: InboxState,
    meId: String,
    onOpen: (String) -> Unit,
    onNewGroup: () -> Unit,
    onLongPress: (String) -> Unit,
    pinMenu: @Composable (Conversation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pins = state.pinned
    val gap = 10.dp
    val tall = 236.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        Row(Modifier.fillMaxWidth().height(tall), horizontalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.weight(1.12f).fillMaxSize()) {
                HeroPinCard(pins[0], state.users, meId, onOpen, onLongPress, Modifier.fillMaxSize())
                pinMenu(pins[0])
            }
            Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                val small = Modifier.weight(1f).fillMaxWidth()
                pins.getOrNull(1)?.let { c -> Box(small) { SmallPinCard(c, state.users, meId, onOpen, onLongPress, Modifier.fillMaxSize()); pinMenu(c) } }
                    ?: NewGroupCard(onNewGroup, small)
                pins.getOrNull(2)?.let { c -> Box(small) { SmallPinCard(c, state.users, meId, onOpen, onLongPress, Modifier.fillMaxSize()); pinMenu(c) } }
                    ?: NewGroupCard(onNewGroup, small)
            }
        }
        OnlineNowCard(state.onlineContacts, Modifier.fillMaxWidth())
    }
}

@Composable
private fun HeroPinCard(c: Conversation, users: Map<String, User>, meId: String, onOpen: (String) -> Unit, onLongPress: (String) -> Unit, modifier: Modifier) {
    // While pressed, the background art slowly zooms inside its clip, like a hover on the web.
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val artScale by animateFloatAsState(if (pressed) 1.08f else 1f, tween(700, easing = Nook.EaseOutExpo), label = "art")
    val members = c.members(users, meId)
    Box(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .combinedClickable(interactionSource = source, indication = null, onLongClick = { onLongPress(c.id) }) { onOpen(c.id) },
    ) {
        GradientArt(c.hue, Modifier.fillMaxSize().graphicsLayer { scaleX = artScale; scaleY = artScale })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))))
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (c.isGroup && c.avatarUrl != null) GroupAvatar(members, 38.dp, photoUrl = c.avatarUrl)
            else if (c.isGroup) AvatarStack(members, 34.dp, ring = Color.Black.copy(alpha = 0.25f)) else Avatar(members.firstOrNull(), 38.dp, ring = Color.Black)
            Spacer(Modifier.weight(1f))
            if (c.unread > 0) CountBadge(c.unread)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(c.title(users, meId), style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            val preview = when {
                c.typingUserId != null -> stringResource(R.string.typing) + "..."
                else -> c.lastMessage?.body?.previewText().orEmpty()
            }
            Text(preview, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SmallPinCard(c: Conversation, users: Map<String, User>, meId: String, onOpen: (String) -> Unit, onLongPress: (String) -> Unit, modifier: Modifier) {
    val members = c.members(users, meId)
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(24.dp))
            .pressable(onLongClick = { onLongPress(c.id) }) { onOpen(c.id) }
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (c.isGroup) GroupAvatar(members, 34.dp, photoUrl = c.avatarUrl, ring = Nook.Ink2) else Avatar(members.firstOrNull(), 34.dp, ring = Nook.Ink2)
            Spacer(Modifier.weight(1f))
            if (c.unread > 0) CountBadge(c.unread) else c.lastMessage?.let {
                Text(Format.relativeTime(it.sentAt, stringResource(R.string.yesterday)), style = MaterialTheme.typography.labelSmall, color = Nook.Mist)
            }
        }
        Column {
            Text(c.title(users, meId), style = MaterialTheme.typography.titleSmall, color = Nook.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                c.lastMessage?.body?.previewText().orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = Nook.Mist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NewGroupCard(onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Nook.Iris.copy(alpha = 0.14f))
            .border(1.dp, Nook.Iris.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
            .pressable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(NookIcons.Users, null, tint = Nook.Iris, modifier = Modifier.size(24.dp))
        Text(stringResource(R.string.new_group), style = MaterialTheme.typography.titleSmall, color = Nook.Bone)
    }
}

@Composable
private fun OnlineNowCard(online: List<User>, modifier: Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulseDot()
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.online), style = MaterialTheme.typography.titleSmall, color = Nook.Bone)
            Text(
                online.joinToString { it.shortName },
                style = MaterialTheme.typography.bodySmall,
                color = Nook.Mist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AvatarStack(online, 32.dp, max = 4, ring = Nook.Ink2)
    }
}

@Composable
fun PulseDot(color: Color = Nook.Sea) {
    val t = rememberInfiniteTransition(label = "pulse")
    val s by t.animateFloat(1f, 2.4f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "s")
    Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(10.dp)
                .graphicsLayer { scaleX = s; scaleY = s; alpha = (2.4f - s) / 1.4f * 0.5f }
                .clip(CircleShape)
                .background(color),
        )
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    }
}

@Composable
fun ConversationRow(
    c: Conversation,
    users: Map<String, User>,
    meId: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val members = c.members(users, meId)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) Nook.Ink3 else Color.Transparent)
            .pressable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (c.isGroup) GroupAvatar(members, 52.dp, photoUrl = c.avatarUrl) else Avatar(members.firstOrNull(), 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    c.title(users, meId),
                    style = MaterialTheme.typography.titleMedium,
                    color = Nook.Bone,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                c.lastMessage?.let {
                    Text(
                        Format.relativeTime(it.sentAt, stringResource(R.string.yesterday)),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (c.unread > 0) Nook.Ember else Nook.Mist,
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.typingUserId != null) {
                    TypingLabel(Modifier.weight(1f))
                } else {
                    val last = c.lastMessage
                    val body = last?.body?.previewText().orEmpty()
                    val text = when {
                        last == null -> if (c.isGroup) pluralStringResource(R.plurals.members, c.memberIds.size, c.memberIds.size) else ""
                        last.senderId == meId -> stringResource(R.string.you_prefix, body)
                        c.isGroup -> "${users[last.senderId]?.shortName.orEmpty()}: $body"
                        else -> body
                    }
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (c.unread > 0) Nook.Bone else Nook.Mist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (c.unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    CountBadge(c.unread)
                } else if (c.pinned) {
                    Icon(NookIcons.Pin, null, tint = Nook.Mist, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
fun TypingLabel(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "typing")
    val p by t.animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "dots")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.typing), style = MaterialTheme.typography.bodyMedium, color = Nook.Ember)
        Spacer(Modifier.width(5.dp))
        repeat(3) { i ->
            val a = if (p.toInt() == i) 1f else 0.35f
            Box(Modifier.padding(horizontal = 1.5.dp).size(4.dp).graphicsLayer { alpha = a }.clip(CircleShape).background(Nook.Ember))
        }
    }
}

@Composable
fun PersonRow(user: User, onClick: (() -> Unit)?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(22.dp))
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(user, 48.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(user.name, style = MaterialTheme.typography.titleMedium, color = Nook.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (user.online) stringResource(R.string.online) else user.bio.ifEmpty { stringResource(R.string.offline) },
                style = MaterialTheme.typography.bodySmall,
                color = if (user.online) Nook.Sea else Nook.Mist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}
