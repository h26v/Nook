package vn.ltdd.nook.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.ltdd.nook.R
import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallLog
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.CallFilter
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.GroupAvatar
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

/** How the outcome of a call looks, in the history and inside a chat. */
private class CallLook(val icon: ImageVector, @StringRes val label: Int, val color: Color)

private fun CallLog.look(): CallLook = when (direction) {
    CallDirection.Incoming -> CallLook(NookIcons.ArrowDownLeft, R.string.call_incoming, Nook.Sea)
    CallDirection.Outgoing -> CallLook(NookIcons.ArrowUpRight, if (unansweredByOthers) R.string.call_no_answer else R.string.call_outgoing, Nook.Mist)
    CallDirection.Missed -> CallLook(NookIcons.ArrowDownLeft, R.string.call_missed, Nook.Danger)
    CallDirection.Declined -> CallLook(NookIcons.ArrowDownLeft, R.string.call_declined, Nook.Mist)
}

@Composable
fun CallsTab(
    calls: List<CallLog>,
    filter: CallFilter,
    onFilter: (CallFilter) -> Unit,
    conversations: List<Conversation>,
    users: Map<String, User>,
    meId: String,
    onOpenChat: (conversationId: String) -> Unit,
    onCall: (conversationId: String, video: Boolean) -> Unit,
    bottomPadding: Dp,
) {
    val listState = rememberLazyListState()
    val byId = conversations.associateBy { it.id }
    val known = calls.filter { it.conversationId in byId }
    val shown = known.filter(filter::accepts)
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item(key = "h") { TabHeader(stringResource(R.string.calls_title)) }
        if (known.isNotEmpty()) item(key = "filters") { CallFilters(filter, onFilter) }
        if (shown.isEmpty()) {
            item(key = "empty") { NoCalls(anyCalls = known.isNotEmpty()) }
        }
        items(shown, key = { it.id }) { call ->
            CallRow(call, byId.getValue(call.conversationId), users, meId, onOpenChat, onCall, Modifier.animateItem().scrollReveal(listState, call.id))
        }
    }
}

@Composable
private fun CallFilters(selected: CallFilter, onSelect: (CallFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CallFilter.entries.forEach { filter ->
            val active = filter == selected
            val background by animateColorAsState(if (active) Nook.Bone else Nook.Ink2, label = "filter")
            val shape = RoundedCornerShape(percent = 50)
            Box(
                Modifier
                    .clip(shape)
                    .background(background)
                    .border(1.dp, if (active) Nook.Bone else Nook.Line, shape)
                    .semantics {
                        role = Role.Tab
                        this.selected = active
                    }
                    .pressable { onSelect(filter) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(stringResource(filter.label), style = MaterialTheme.typography.labelMedium, color = if (active) Nook.Ink else Nook.Mist)
            }
        }
    }
}

private val CallFilter.label: Int
    @StringRes get() = when (this) {
        CallFilter.All -> R.string.calls_all
        CallFilter.Missed -> R.string.call_missed
        CallFilter.Incoming -> R.string.call_incoming
        CallFilter.Outgoing -> R.string.call_outgoing
    }

@Composable
private fun NoCalls(anyCalls: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(if (anyCalls) R.string.calls_empty_filter else R.string.calls_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = Nook.Bone,
            textAlign = TextAlign.Center,
        )
        if (!anyCalls) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.calls_empty_body), style = MaterialTheme.typography.bodyMedium, color = Nook.Mist, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun CallRow(
    call: CallLog,
    conv: Conversation,
    users: Map<String, User>,
    meId: String,
    onOpenChat: (String) -> Unit,
    onCall: (String, Boolean) -> Unit,
    modifier: Modifier,
) {
    val members = conv.members(users, meId)
    Row(
        modifier.fillMaxWidth().pressable { onOpenChat(conv.id) }.padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (conv.isGroup) GroupAvatar(members, 50.dp, photoUrl = conv.avatarUrl) else Avatar(members.firstOrNull(), 50.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                conv.title(users, meId),
                style = MaterialTheme.typography.titleMedium,
                color = if (call.direction == CallDirection.Missed) Nook.Danger else Nook.Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            CallOutcome(call, Format.dayAndTime(call.at, stringResource(R.string.yesterday)))
        }
        Spacer(Modifier.width(10.dp))
        CallBackButton(call.video) { onCall(conv.id, call.video) }
    }
}

/** "Outgoing · 14:05 · 2:31", with an arrow for the direction. */
@Composable
private fun CallOutcome(call: CallLog, time: String) {
    val look = call.look()
    val duration = if (call.durationSec > 0) " · ${Format.duration(call.durationSec)}" else ""
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(look.icon, null, tint = look.color, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text("${stringResource(look.label)} · $time$duration", style = MaterialTheme.typography.bodySmall, color = Nook.Mist)
    }
}

@Composable
private fun CallBackButton(video: Boolean, onClick: () -> Unit) = IconCircle(
    if (video) NookIcons.Video else NookIcons.Phone,
    stringResource(if (video) R.string.video_call else R.string.voice_call),
    onClick,
    size = 42.dp,
)

/** A past call among the messages of its chat: ours on the right, received ones on the left. */
@Composable
internal fun CallEntry(call: CallLog, onCall: (video: Boolean) -> Unit, maxWidth: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = if (call.direction == CallDirection.Outgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .widthIn(max = maxWidth)
                .clip(shape)
                .background(Nook.Ink2)
                .border(1.dp, Nook.Line, shape)
                .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    stringResource(if (call.video) R.string.video_call else R.string.voice_call),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (call.direction == CallDirection.Missed) Nook.Danger else Nook.Bone,
                )
                CallOutcome(call, Format.clock(call.at))
            }
            Spacer(Modifier.width(14.dp))
            CallBackButton(call.video) { onCall(call.video) }
        }
    }
}
