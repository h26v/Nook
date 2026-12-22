package vn.ltdd.nook

import android.app.Application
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

    val services: AppServices by lazy {
        AppServices(
            attachments = AndroidAttachmentSource(this),
            voicePlayer = VoicePlayer(this, appScope),
            calls = CallManager(repository, appScope) { listener -> WebRtcCallEngine(this, listener) },
            notifications = notificationPrefs,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // The fake back end has no real messages or calls to notify about.
        if (!BuildConfig.USE_FAKE_BACKEND) {
            BackgroundNotifier(this, repository, services.calls, notificationPrefs, appScope).start()
        }
    }
}
