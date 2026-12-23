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
    /** A conversation to open, set when the user taps a message notification. */
    val openChatRequests: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** Set when the user taps a notification about a friend request. */
    val openFriendsRequests: kotlinx.coroutines.flow.MutableStateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false),
    /** Notification settings; null in previews and tests. */
    val notifications: vn.ltdd.nook.notify.NotificationPrefs? = null,
    /** Installs new versions; null where the app does not update itself (debug builds, previews, tests). */
    val updates: vn.ltdd.nook.update.UpdateManager? = null,
)

val LocalAppServices = staticCompositionLocalOf { AppServices() }
