package vn.ltdd.nook.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.ltdd.nook.data.Attachment
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns picked or recorded media into [Attachment]s. An interface so the chat ViewModel can be
 * unit tested without Android: tests pass null and get the simulated attachments.
 */
interface AttachmentSource {
    suspend fun photo(uri: String): Attachment?
    suspend fun file(uri: String): Attachment?

    /** @return false if the microphone could not be opened. */
    fun startRecording(): Boolean

    /** @return the voice note, or null if it was too short to keep. */
    suspend fun stopRecording(): Attachment?
    fun cancelRecording()

    /** A fresh content:// uri the camera app can write a photo to. */
    fun newCameraUri(): String
}

class AndroidAttachmentSource(private val context: Context) : AttachmentSource {
    private val resolver get() = context.contentResolver
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartedAt = 0L

    override suspend fun photo(uri: String): Attachment? = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        val (name, _) = describe(parsed) ?: return@withContext null
        // Downscale to at most 1600 px and re-encode as JPEG: faster uploads, and EXIF rotation is applied.
        val bytes = resolver.openInputStream(parsed)?.use { it.readBytes() } ?: return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return@withContext null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PHOTO_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@withContext null
        val rotated = rotate(decoded, exifRotation(bytes))
        val scale = MAX_PHOTO_SIDE.toFloat() / maxOf(rotated.width, rotated.height)
        val finalBitmap = if (scale < 1f) Bitmap.createScaledBitmap(rotated, (rotated.width * scale).toInt(), (rotated.height * scale).toInt(), true) else rotated
        val jpeg = ByteArrayOutputStream().use { out ->
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        Attachment(
            kind = Attachment.Kind.Photo,
            fileName = name.substringBeforeLast('.') + ".jpg",
            mimeType = "image/jpeg",
            sizeBytes = jpeg.size.toLong(),
            localUri = uri,
            width = finalBitmap.width,
            height = finalBitmap.height,
            read = { jpeg },
        )
    }

    override suspend fun file(uri: String): Attachment? = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        val (name, size) = describe(parsed) ?: return@withContext null
        val mime = resolver.getType(parsed) ?: "application/octet-stream"
        Attachment(
            kind = Attachment.Kind.File,
            fileName = name,
            mimeType = mime,
            sizeBytes = size,
            localUri = uri,
            read = { withContext(Dispatchers.IO) { resolver.openInputStream(parsed)!!.use { it.readBytes() } } },
        )
    }

    override fun startRecording(): Boolean {
        cancelRecording()
        val file = File(context.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            recordingFile = file
            recordingStartedAt = SystemClock.elapsedRealtime()
            true
        } catch (_: Exception) {
            r.release()
            false
        }
    }

    override suspend fun stopRecording(): Attachment? {
        val r = recorder ?: return null
        val file = recordingFile ?: return null
        recorder = null
        recordingFile = null
        val millis = SystemClock.elapsedRealtime() - recordingStartedAt
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok || millis < MIN_VOICE_MS) {
            file.delete()
            return null
        }
        return Attachment(
            kind = Attachment.Kind.Voice,
            fileName = file.name,
            mimeType = "audio/mp4",
            sizeBytes = file.length(),
            localUri = Uri.fromFile(file).toString(),
            seconds = ((millis + 500) / 1000).toInt().coerceAtLeast(1),
            read = { withContext(Dispatchers.IO) { file.readBytes() } },
        )
    }

    override fun cancelRecording() {
        recorder?.let { r ->
            runCatching { r.stop() }
            r.release()
        }
        recorder = null
        recordingFile?.delete()
        recordingFile = null
    }

    override fun newCameraUri(): String {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
        return androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file).toString()
    }

    /** Display name and size of a content uri. */
    private fun describe(uri: Uri): Pair<String, Long>? {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return null)
            return f.name to f.length()
        }
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0)?.takeIf { it.isNotBlank() }
                val size = if (c.isNull(1)) -1L else c.getLong(1)
                if (name != null) return name to size
            }
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri)) ?: "bin"
        return "file-${System.currentTimeMillis()}.$ext" to -1L
    }

    private fun exifRotation(bytes: ByteArray): Int = runCatching {
        when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bitmap
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    private companion object {
        const val MAX_PHOTO_SIDE = 1600
        const val MIN_VOICE_MS = 700L
    }
}

/** What the shared voice player is doing: which url is playing and how far along it is (0..1). */
data class VoiceState(val url: String? = null, val progress: Float = 0f, val playing: Boolean = false)

/** One ExoPlayer for all voice notes, so starting one note stops the previous one. */
class VoicePlayer(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private var player: ExoPlayer? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(VoiceState())
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    fun toggle(url: String) {
        val current = _state.value
        val p = player ?: ExoPlayer.Builder(appContext).build().also { created ->
            player = created
            created.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) stop()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.value = _state.value.copy(playing = isPlaying)
                }
            })
        }
        if (current.url == url) {
            if (p.isPlaying) p.pause() else p.play()
            return
        }
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.play()
        _state.value = VoiceState(url, 0f, true)
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                val duration = p.duration
                if (duration > 0) _state.value = _state.value.copy(progress = (p.currentPosition.toFloat() / duration).coerceIn(0f, 1f))
                delay(100)
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        player?.stop()
        _state.value = VoiceState()
    }

    fun release() {
        stop()
        player?.release()
        player = null
    }
}
