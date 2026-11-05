package vn.ltdd.nook.ui

import androidx.compose.runtime.staticCompositionLocalOf
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.media.AttachmentSource
import vn.ltdd.nook.media.VoicePlayer

/**
 * Android services that screens need besides the repository. Provided by MainActivity; every field is
 * nullable so previews and unit tests work without them (attachments and calls are then simulated).
 */
class AppServices(
    val attachments: AttachmentSource? = null,
    val voicePlayer: VoicePlayer? = null,
    val calls: CallManager? = null,
)

val LocalAppServices = staticCompositionLocalOf { AppServices() }
