package vn.ltdd.nook

import android.app.Application
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.call.WebRtcCallEngine
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FakeChatRepository
import vn.ltdd.nook.data.remote.DataStoreTokenStore
import vn.ltdd.nook.data.remote.RemoteChatRepository
import vn.ltdd.nook.data.remote.fakeSessionDataStore
import vn.ltdd.nook.data.remote.sessionDataStore
import vn.ltdd.nook.media.AndroidAttachmentSource
import vn.ltdd.nook.media.VoicePlayer
import vn.ltdd.nook.notify.BackgroundNotifier
import vn.ltdd.nook.notify.NotificationPrefs
import vn.ltdd.nook.ui.AppServices
import java.util.concurrent.TimeUnit
import vn.ltdd.nook.update.ApkInstaller
import vn.ltdd.nook.update.NoUpdates
import vn.ltdd.nook.update.RemoteUpdateSource
import vn.ltdd.nook.update.UpdateAlarm
import vn.ltdd.nook.update.UpdateManager
import vn.ltdd.nook.update.isUnmetered

/**
 * Creates shared dependencies (a simple service locator). The back end is chosen at build time:
 * `nook.backend=remote` uses the Ktor server at `nook.serverUrl`, anything else the offline fake.
 * Screens only see [ChatRepository], so they are identical in both modes.
 */
class NookApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    val repository: ChatRepository by lazy {
        if (BuildConfig.USE_FAKE_BACKEND) {
            FakeChatRepository(appScope, profiles = DataStoreTokenStore(fakeSessionDataStore))
        } else {
            RemoteChatRepository(BuildConfig.SERVER_URL, DataStoreTokenStore(sessionDataStore), appScope, http)
        }
    }

    val notificationPrefs: NotificationPrefs by lazy { NotificationPrefs(this) }

    val foreground: AppForeground by lazy { AppForeground(this) }

    val services: AppServices by lazy {
        val calls = CallManager(repository, appScope) { listener -> WebRtcCallEngine(this, listener) }
        AppServices(
            attachments = AndroidAttachmentSource(this),
            voicePlayer = VoicePlayer(this, appScope),
            calls = calls,
            notifications = notificationPrefs,
            updates = if (BuildConfig.SELF_UPDATE) updateManager(calls) else null,
        )
    }

    val updateAlarm: UpdateAlarm by lazy { UpdateAlarm(this) }

    private fun updateManager(calls: CallManager) = UpdateManager(
        source = if (BuildConfig.USE_FAKE_BACKEND) NoUpdates else RemoteUpdateSource(BuildConfig.SERVER_URL, http),
        installer = ApkInstaller(this),
        directory = File(cacheDir, "update"),
        currentVersion = BuildConfig.VERSION_CODE,
        scope = appScope,
        foreground = foreground.visible,
        busy = calls.inCall,
        unmetered = { isUnmetered(this) },
        pause = updateAlarm::pause,
    )

    private var notifier: BackgroundNotifier? = null

    override fun onCreate() {
        super.onCreate()
        // The fake back end has no real messages or calls to notify about.
        if (!BuildConfig.USE_FAKE_BACKEND) {
            notifier = BackgroundNotifier(this, repository, services.calls, notificationPrefs, appScope, foreground.visible).also { it.start() }
        }
        foreground // Has to see the first screen open.
        services.updates?.start()
    }

    /** Runs once after an update has replaced the app. */
    fun onUpdated(done: () -> Unit) = notifier?.resumeAfterUpdate(done) ?: done()
}
