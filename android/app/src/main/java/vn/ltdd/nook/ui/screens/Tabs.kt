package vn.ltdd.nook.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.ltdd.nook.R
import vn.ltdd.nook.data.CallDirection
import vn.ltdd.nook.data.CallLog
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.GroupAvatar
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.LanguageToggle
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.members
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.ui.title

@Composable
private fun TabHeader(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 16.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge, color = Nook.Bone, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun ContactsTab(contacts: List<User>, onOpenPerson: (User) -> Unit, onAdd: () -> Unit, bottomPadding: Dp) {
    val listState = rememberLazyListState()
    val sorted = contacts.sortedWith(compareByDescending<User> { it.online }.thenBy(SearchText.vietnameseOrder) { it.shortName })
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item(key = "h") {
            TabHeader(stringResource(R.string.contacts_title)) {
                IconCircle(NookIcons.Plus, stringResource(R.string.action_add_contact), onAdd, size = 48.dp, background = Nook.Bone, tint = Nook.Ink, bordered = false)
            }
        }
        items(sorted, key = { it.id }) { u ->
            PersonRow(
                u,
                onClick = { onOpenPerson(u) },
                modifier = Modifier.animateItem().scrollReveal(listState, u.id),
            ) {
                Text(PhoneNumbers.formatVn(u.phone), style = MaterialTheme.typography.labelSmall, color = Nook.Mist)
            }
        }
    }
}

@Composable
fun CallsTab(
    calls: List<CallLog>,
    conversations: List<Conversation>,
    users: Map<String, User>,
    meId: String,
    onCall: (conversationId: String, video: Boolean) -> Unit,
    bottomPadding: Dp,
) {
    val listState = rememberLazyListState()
    val byId = conversations.associateBy { it.id }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding)) {
        item(key = "h") { TabHeader(stringResource(R.string.calls_title)) }
        items(calls, key = { it.id }) { call ->
            val conv = byId[call.conversationId] ?: return@items
            CallRow(call, conv, users, meId, onCall, Modifier.animateItem().scrollReveal(listState, call.id))
        }
    }
}

@Composable
private fun CallRow(call: CallLog, conv: Conversation, users: Map<String, User>, meId: String, onCall: (String, Boolean) -> Unit, modifier: Modifier) {
    val members = conv.members(users, meId)
    val (icon, label, color) = when (call.direction) {
        CallDirection.Incoming -> Triple(NookIcons.ArrowDownLeft, R.string.call_incoming, Nook.Sea)
        CallDirection.Outgoing -> Triple(NookIcons.ArrowUpRight, R.string.call_outgoing, Nook.Mist)
        CallDirection.Missed -> Triple(NookIcons.ArrowDownLeft, R.string.call_missed, Nook.Danger)
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (conv.isGroup) GroupAvatar(members, 50.dp) else Avatar(members.firstOrNull(), 50.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                conv.title(users, meId),
                style = MaterialTheme.typography.titleMedium,
                color = if (call.direction == CallDirection.Missed) Nook.Danger else Nook.Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = color, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                val extra = if (call.durationSec > 0) " · ${Format.duration(call.durationSec)}" else ""
                Text(
                    "${stringResource(label)} · ${Format.relativeTime(call.at, stringResource(R.string.yesterday))}$extra",
                    style = MaterialTheme.typography.bodySmall,
                    color = Nook.Mist,
                )
            }
        }
        IconCircle(
            if (call.video) NookIcons.Video else NookIcons.Phone,
            stringResource(if (call.video) R.string.video_call else R.string.voice_call),
            { onCall(conv.id, call.video) },
            size = 42.dp,
        )
    }
}

@Composable
fun ProfileTab(
    me: User?,
    onEdit: () -> Unit,
    onSignOut: () -> Unit,
    bottomPadding: Dp,
) {
    val context = LocalContext.current
    var notifications by rememberSaveable { mutableStateOf(true) }
    val comingSoon = stringResource(R.string.coming_soon)
    val inviteText = stringResource(R.string.invite_message)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = bottomPadding),
    ) {
        TabHeader(stringResource(R.string.profile_title))
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(me, 108.dp)
            Spacer(Modifier.height(16.dp))
            Text(me?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium, color = Nook.Bone, textAlign = TextAlign.Center)
            Text(me?.phone?.let(PhoneNumbers::formatVn).orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Nook.Mist)
            if (!me?.bio.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(me?.bio.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = Nook.Bone.copy(alpha = 0.85f), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            NookButton(stringResource(R.string.edit_profile), onEdit, tone = ButtonTone.Ghost, icon = NookIcons.Edit, height = 48.dp)
        }
        Spacer(Modifier.height(30.dp))

        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Nook.Ink2)
                .border(1.dp, Nook.Line, RoundedCornerShape(26.dp)),
        ) {
            SettingRow(NookIcons.Globe, stringResource(R.string.language), Nook.Iris) { LanguageToggle() }
            SettingRow(NookIcons.Bell, stringResource(R.string.notifications), Nook.Ember) {
                Switch(
                    checked = notifications,
                    onCheckedChange = { notifications = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Nook.Ink,
                        checkedTrackColor = Nook.Bone,
                        uncheckedThumbColor = Nook.Mist,
                        uncheckedTrackColor = Nook.Ink3,
                        uncheckedBorderColor = Nook.Line,
                    ),
                )
            }
            SettingRow(NookIcons.Lock, stringResource(R.string.privacy), Nook.Sea, onClick = { Toast.makeText(context, comingSoon, Toast.LENGTH_SHORT).show() }) {
                Icon(NookIcons.ChevronRight, null, tint = Nook.Mist, modifier = Modifier.size(18.dp))
            }
            SettingRow(NookIcons.Edit, stringResource(R.string.change_password), Nook.Bone, onClick = { Toast.makeText(context, comingSoon, Toast.LENGTH_SHORT).show() }) {
                Icon(NookIcons.ChevronRight, null, tint = Nook.Mist, modifier = Modifier.size(18.dp))
            }
            SettingRow(NookIcons.LogOut, stringResource(R.string.sign_out), Nook.Danger, labelColor = Nook.Danger, onClick = onSignOut, divider = false) {}
        }

        Spacer(Modifier.height(40.dp))
        // Action: large, high-contrast call-to-action block.
        MeshBackground(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp)),
            intensity = 0.7f,
        ) {
            Column(Modifier.padding(26.dp)) {
                Text(stringResource(R.string.invite_title), style = MaterialTheme.typography.displayMedium, color = Nook.Bone)
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.invite_body), style = MaterialTheme.typography.bodyLarge, color = Nook.Bone.copy(alpha = 0.75f))
                Spacer(Modifier.height(24.dp))
                NookButton(
                    stringResource(R.string.invite_cta),
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, inviteText)
                        context.startActivity(Intent.createChooser(send, null))
                    },
                    tone = ButtonTone.Ember,
                    icon = NookIcons.ArrowUpRight,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    labelColor: Color = Nook.Bone,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = labelColor, modifier = Modifier.weight(1f))
            trailing()
        }
        if (divider) Box(Modifier.padding(start = 68.dp).fillMaxWidth().height(1.dp).background(Nook.Line.copy(alpha = 0.7f)))
    }
}
