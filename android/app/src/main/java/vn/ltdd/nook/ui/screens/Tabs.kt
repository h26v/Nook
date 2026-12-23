package vn.ltdd.nook.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import vn.ltdd.nook.BuildConfig
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.components.NookField
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import vn.ltdd.nook.R
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.User
import vn.ltdd.nook.data.Usernames
import vn.ltdd.nook.ui.components.Avatar
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.LanguageToggle
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.components.scrollReveal
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.update.UpdateState

@Composable
internal fun TabHeader(title: String, action: (@Composable () -> Unit)? = null) {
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
                Text(if (u.phone.isEmpty()) Usernames.display(u.username) else PhoneNumbers.formatVn(u.phone), style = MaterialTheme.typography.labelSmall, color = Nook.Mist)
            }
        }
    }
}

@Composable
fun ProfileTab(
    me: User?,
    onEdit: () -> Unit,
    onSignOut: () -> Unit,
    bottomPadding: Dp,
    notificationsEnabled: Boolean = true,
    onNotificationsChange: (Boolean) -> Unit = {},
    /** False while Android may stop the background connection; shows a row that asks to allow it. */
    backgroundAllowed: Boolean = true,
    onAllowBackground: () -> Unit = {},
    onChangePassword: suspend (current: String, new: String) -> String? = { _, _ -> null },
    /** Null when the app does not update itself; the row then only shows the version. */
    update: UpdateState? = null,
    onUpdate: () -> Unit = {},
) {
    val context = LocalContext.current
    val inviteText = stringResource(R.string.invite_message)
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var changingPassword by rememberSaveable { mutableStateOf(false) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onNotificationsChange(granted)
    }
    fun setNotifications(on: Boolean) {
        val needsPermission = on && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else onNotificationsChange(on)
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = Nook.Ink2,
            title = { Text(stringResource(R.string.sign_out_confirm_title), color = Nook.Bone) },
            text = { Text(stringResource(R.string.sign_out_confirm_body), color = Nook.Mist) },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text(stringResource(R.string.sign_out), color = Nook.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.cancel), color = Nook.Bone) } },
        )
    }
    if (changingPassword) ChangePasswordDialog(onChangePassword, onClose = { changingPassword = false })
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
            Text(
                listOf(Usernames.display(me?.username.orEmpty()), me?.phone?.let(PhoneNumbers::formatVn).orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = Nook.Mist,
                textAlign = TextAlign.Center,
            )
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
                    checked = notificationsEnabled,
                    onCheckedChange = ::setNotifications,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Nook.Ink,
                        checkedTrackColor = Nook.Bone,
                        uncheckedThumbColor = Nook.Mist,
                        uncheckedTrackColor = Nook.Ink3,
                        uncheckedBorderColor = Nook.Line,
                    ),
                )
            }
            if (notificationsEnabled && !backgroundAllowed) {
                SettingRow(NookIcons.Bell, stringResource(R.string.allow_background), Nook.Ember, labelColor = Nook.Ember, onClick = onAllowBackground) {
                    Icon(NookIcons.ChevronRight, null, tint = Nook.Mist, modifier = Modifier.size(18.dp))
                }
            }
            SettingRow(NookIcons.Lock, stringResource(R.string.change_password), Nook.Sea, onClick = { changingPassword = true }) {
                Icon(NookIcons.ChevronRight, null, tint = Nook.Mist, modifier = Modifier.size(18.dp))
            }
            if (update == null) {
                SettingRow(NookIcons.Download, stringResource(R.string.app_version), Nook.Iris) {
                    Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelMedium, color = Nook.Mist)
                }
            } else {
                val waiting = update is UpdateState.Available || update is UpdateState.Ready
                val failed = update is UpdateState.Failed
                SettingRow(
                    NookIcons.Download,
                    updateLabel(update),
                    Nook.Iris,
                    labelColor = if (waiting) Nook.Ember else if (failed) Nook.Danger else Nook.Bone,
                    onClick = onUpdate,
                ) {
                    val side = when (update) {
                        is UpdateState.Available -> Format.fileSize(update.update.sizeBytes)
                        is UpdateState.Downloading -> stringResource(R.string.percent, (update.progress * 100).toInt())
                        else -> BuildConfig.VERSION_NAME
                    }
                    Text(side, style = MaterialTheme.typography.labelMedium, color = Nook.Mist)
                }
            }
            SettingRow(NookIcons.LogOut, stringResource(R.string.sign_out), Nook.Danger, labelColor = Nook.Danger, onClick = { confirmSignOut = true }, divider = false) {}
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

/** Current password, then the new one twice. Errors from the server are shown under the fields. */
@Composable
private fun ChangePasswordDialog(onChange: suspend (String, String) -> String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val done = stringResource(R.string.password_changed)
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        containerColor = Nook.Ink2,
        title = { Text(stringResource(R.string.change_password), color = Nook.Bone) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NookField(current, { current = it; error = null }, stringResource(R.string.label_current_password), password = true)
                NookField(new, { new = it; error = null }, stringResource(R.string.label_new_password), password = true)
                NookField(confirm, { confirm = it; error = null }, stringResource(R.string.label_confirm_password), password = true)
                error?.let { Text(stringResource(it), color = Nook.Danger, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && current.isNotEmpty() && new.isNotEmpty(),
                onClick = {
                    error = when {
                        new.length < 6 -> R.string.error_password_short
                        new != confirm -> R.string.error_password_mismatch
                        else -> null
                    }
                    if (error == null) {
                        busy = true
                        scope.launch {
                            val result = onChange(current, new)
                            busy = false
                            when (result) {
                                null -> {
                                    Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
                                    onClose()
                                }
                                "wrong_password" -> error = R.string.error_wrong_password
                                "weak_password" -> error = R.string.error_password_short
                                else -> error = R.string.error_network
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.save), color = Nook.Bone) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.cancel), color = Nook.Mist) } },
    )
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
