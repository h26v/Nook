package vn.ltdd.nook

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FakeChatRepository

/**
 * Creates shared dependencies (a simple service locator). Once the back end exists,
 * point [repository] at an implementation that calls the real API; screens stay unchanged.
 */
class NookApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val repository: ChatRepository by lazy { FakeChatRepository(appScope) }
}
