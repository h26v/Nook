package vn.ltdd.nook.ui.screens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vn.ltdd.nook.R
import vn.ltdd.nook.ui.Format
import vn.ltdd.nook.ui.theme.Nook
import vn.ltdd.nook.update.UpdateManager
import vn.ltdd.nook.update.UpdateState

/** Asks about an update that does not install by itself. */
@Composable
fun UpdateDialog(updates: UpdateManager) {
    val offer by updates.offer.collectAsStateWithLifecycle()
    val (title, body, action) = when (val state = offer) {
        is UpdateState.Available -> Triple(
            stringResource(R.string.update_available_title, state.update.versionName),
            stringResource(R.string.update_available_body, Format.fileSize(state.update.sizeBytes)),
            stringResource(R.string.update_download),
        )
        is UpdateState.Ready -> Triple(
            stringResource(R.string.update_ready_title, state.update.versionName),
            stringResource(R.string.update_ready_body),
            stringResource(R.string.update_install),
        )
        else -> return
    }
    AlertDialog(
        onDismissRequest = updates::postpone,
        containerColor = Nook.Ink2,
        title = { Text(title, color = Nook.Bone) },
        text = { Text(body, color = Nook.Mist) },
        confirmButton = { TextButton(onClick = updates::next) { Text(action, color = Nook.Ember) } },
        dismissButton = { TextButton(onClick = updates::postpone) { Text(stringResource(R.string.update_later), color = Nook.Bone) } },
    )
}

/** What the update row in Profile says; tapping it calls [UpdateManager.next]. */
@Composable
internal fun updateLabel(state: UpdateState): String = when (state) {
    UpdateState.Idle -> stringResource(R.string.update_check)
    UpdateState.Checking -> stringResource(R.string.update_checking)
    UpdateState.UpToDate -> stringResource(R.string.update_none)
    is UpdateState.Available -> stringResource(R.string.update_row_download, state.update.versionName)
    is UpdateState.Downloading -> stringResource(R.string.update_downloading, state.update.versionName)
    is UpdateState.Ready -> stringResource(R.string.update_row_install, state.update.versionName)
    is UpdateState.Installing -> stringResource(R.string.update_installing)
    is UpdateState.Failed -> stringResource(
        when (state.step) {
            UpdateState.Step.Check -> R.string.update_failed_check
            UpdateState.Step.Download -> R.string.update_failed_download
            UpdateState.Step.Install -> R.string.update_failed_install
        },
    )
}
