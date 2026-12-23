package vn.ltdd.nook.ui.components

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

/**
 * Lets the user choose photos from the device. Call the returned function to open the picker.
 *
 * Before Android 13 the Photo Picker is a Google Play services backport that may first download an update
 * (and stalls on emulators such as LDPlayer), so older versions use the regular content chooser.
 */
@Composable
fun rememberPhotoPicker(onPicked: (uri: String) -> Unit): () -> Unit {
    val done = { uri: Uri? -> if (uri != null) onPicked(uri.toString()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), done)
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), done)
    return { if (Build.VERSION.SDK_INT >= 33) picker.launch(imagesOnly) else chooser.launch("image/*") }
}

/** Like [rememberPhotoPicker], for several photos at once. */
@Composable
fun rememberPhotosPicker(onPicked: (uris: List<String>) -> Unit): () -> Unit {
    val done = { uris: List<Uri> -> if (uris.isNotEmpty()) onPicked(uris.map(Uri::toString)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS), done)
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents(), done)
    return { if (Build.VERSION.SDK_INT >= 33) picker.launch(imagesOnly) else chooser.launch("image/*") }
}

private val imagesOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

/** Each photo becomes a message of its own, so a slip of the finger should not send the whole gallery. */
private const val MAX_PHOTOS = 20
