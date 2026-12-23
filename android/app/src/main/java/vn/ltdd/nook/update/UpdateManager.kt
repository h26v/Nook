package vn.ltdd.nook.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

/** A version of the app that can be installed. [path] is relative to the server. */
@Serializable
data class AppUpdate(val versionCode: Int, val versionName: String, val path: String, val sha256: String, val sizeBytes: Long)

/** Where new versions come from. */
interface UpdateSource {
    /** The newest published version (it may be the installed one), or null when nothing is published. */
    suspend fun latest(): AppUpdate?

    /** Writes the APK to [target]; [onProgress] gets 0..1. Throws when it fails. */
    suspend fun download(update: AppUpdate, target: File, onProgress: (Float) -> Unit)
}

/** The offline demo build has no server to get updates from. */
object NoUpdates : UpdateSource {
    override suspend fun latest(): AppUpdate? = null
    override suspend fun download(update: AppUpdate, target: File, onProgress: (Float) -> Unit) = error("no updates")
}

interface UpdateInstaller {
    /** Whether the user lets this app install apps ("Install unknown apps"). */
    val allowed: Boolean

    /**
     * Whether an update may install without the user: Android does not ask (12+, once [allowed]), and the app is known
     * to start again by itself afterwards. Otherwise messages would stop arriving until the user opens it.
     */
    val silent: Boolean

    /** Opens the system screen where the user can allow it. */
    fun askPermission()

    /** Hands the APK to Android, which closes the app when it goes well. Problems come back through [UpdateManager]. */
    suspend fun install(apk: File)
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState

    /** Found, but not downloaded: the phone is on mobile data and the user has not asked for it. */
    data class Available(val update: AppUpdate) : UpdateState
    data class Downloading(val update: AppUpdate, val progress: Float) : UpdateState
    data class Ready(val update: AppUpdate) : UpdateState
    data class Installing(val update: AppUpdate) : UpdateState
    data class Failed(val step: Step) : UpdateState

    enum class Step { Check, Download, Install }
}

/**
 * Keeps the app up to date without a store. It looks for a new version when the app opens and every few hours,
 * downloads it on Wi-Fi, and installs it:
 * - where that is possible ([UpdateInstaller.silent]), by itself once the app has been out of sight for a while;
 * - otherwise when the user agrees ([offer] is what to ask about), after which Android asks once more.
 *
 * Installing closes the app, so it never happens during a call ([busy]).
 */
class UpdateManager(
    private val source: UpdateSource,
    private val installer: UpdateInstaller,
    private val directory: File,
    private val currentVersion: Int,
    private val scope: CoroutineScope,
    private val foreground: StateFlow<Boolean>,
    private val busy: StateFlow<Boolean>,
    private val unmetered: () -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    /** Waits this many milliseconds. A plain delay stands still while the phone sleeps, so the app uses an alarm. */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The version the user said "later" to; not asked again until the app restarts. */
    private val postponed = MutableStateFlow(0)

    /** A version that did not install unattended; only the user can start it again. */
    private val refused = MutableStateFlow(0)

    /** An update to ask the user about: one that will not install by itself. */
    val offer: StateFlow<UpdateState?> = combine(_state, postponed, refused) { state, later, _ ->
        when (state) {
            is UpdateState.Available -> state.takeIf { it.update.versionCode != later }
            is UpdateState.Ready -> state.takeIf { it.update.versionCode != later && !installsItself(it.update) }
            else -> null
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private var work: Job? = null
    private var lastCheck: Long? = null
    private var installWhenAllowed = false

    /** When the wait for an unattended install began. */
    private var waitingSince: Long? = null

    fun start() {
        scope.launch {
            foreground.collectLatest { visible ->
                if (visible && installWhenAllowed) {
                    installWhenAllowed = false
                    if (installer.allowed) install()
                }
                if (visible) askIfOverdue()
                while (true) {
                    val last = lastCheck
                    if (last == null || now() - last >= CHECK_EVERY_MS) check(byUser = false)
                    if (!visible) {
                        work?.join()
                        if (canInstallItself()) {
                            // Out of sight also means "picking a photo" or "taking one". Give the user time to come back.
                            waitingSince = now()
                            pause(AWAY_MS)
                            busy.first { !it }
                            if (canInstallItself()) install()
                        }
                    }
                    pause(CHECK_EVERY_MS)
                }
            }
        }
    }

    /** Some phones freeze an app soon after the user leaves it, and drop its alarms. Then nothing installs by itself. */
    private fun askIfOverdue() {
        val since = waitingSince ?: return
        waitingSince = null
        val ready = _state.value as? UpdateState.Ready ?: return
        if (now() - since > 2 * AWAY_MS) refused.value = ready.update.versionCode
    }

    /** The one button of the settings row: does whatever comes next. */
    fun next() {
        when (val state = _state.value) {
            is UpdateState.Available -> download(state.update)
            is UpdateState.Ready -> installOrAskPermission()
            is UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> Unit
            else -> check(byUser = true)
        }
    }

    fun postpone() {
        when (val state = _state.value) {
            is UpdateState.Available -> postponed.value = state.update.versionCode
            is UpdateState.Ready -> postponed.value = state.update.versionCode
            else -> Unit
        }
    }

    /** Android's answer to [UpdateInstaller.install], when the app is still running to hear it. */
    fun installFailed(cancelledByUser: Boolean) {
        val update = installing() ?: return
        refused.value = update.versionCode
        if (cancelledByUser) postponed.value = update.versionCode
        _state.value = if (cancelledByUser) UpdateState.Ready(update) else UpdateState.Failed(UpdateState.Step.Install)
    }

    /**
     * Android wants the user to confirm. They may walk away from its question without an answer, so the update
     * goes back to "ready" either way.
     * @param asked true when Android's question is on screen, false when nobody was looking at the app.
     */
    fun installNeedsUser(asked: Boolean) {
        val update = installing() ?: return
        refused.value = update.versionCode
        if (asked) postponed.value = update.versionCode
        _state.value = UpdateState.Ready(update)
    }

    private fun installing(): AppUpdate? = when (val state = _state.value) {
        is UpdateState.Installing -> state.update
        is UpdateState.Ready -> state.update
        else -> null
    }

    private fun canInstallItself() = (_state.value as? UpdateState.Ready)?.let { installsItself(it.update) } == true

    private fun installsItself(update: AppUpdate) = installer.silent && update.versionCode != refused.value

    private fun check(byUser: Boolean) {
        if (work?.isActive == true || _state.value is UpdateState.Installing) return
        work = scope.launch {
            val before = _state.value
            if (byUser || before is UpdateState.Idle) _state.value = UpdateState.Checking
            val update = runCatching { withContext(io) { source.latest() } }.getOrElse {
                if (it is CancellationException) throw it
                // Being offline is not worth a message unless the user asked.
                _state.value = if (byUser) UpdateState.Failed(UpdateState.Step.Check) else before
                return@launch
            }
            lastCheck = now()
            if (update == null || update.versionCode <= currentVersion) {
                withContext(io) { directory.deleteRecursively() }
                _state.value = UpdateState.UpToDate
                return@launch
            }
            when {
                withContext(io) { isComplete(update) } -> _state.value = UpdateState.Ready(update)
                unmetered() -> fetch(update)
                else -> _state.value = UpdateState.Available(update)
            }
        }
    }

    private fun download(update: AppUpdate) {
        if (work?.isActive == true) return
        work = scope.launch { fetch(update) }
    }

    private suspend fun fetch(update: AppUpdate) {
        _state.value = UpdateState.Downloading(update, 0f)
        val done = runCatching {
            withContext(io) {
                directory.deleteRecursively()
                directory.mkdirs()
                val apk = fileFor(update)
                source.download(update, apk) { _state.value = UpdateState.Downloading(update, it) }
                isComplete(update).also { if (!it) apk.delete() }
            }
        }.getOrElse { if (it is CancellationException) throw it else false }
        _state.value = if (done) UpdateState.Ready(update) else UpdateState.Failed(UpdateState.Step.Download)
    }

    private fun installOrAskPermission() {
        if (installer.allowed) {
            install()
        } else {
            installWhenAllowed = true
            installer.askPermission()
        }
    }

    private fun install() {
        val update = (_state.value as? UpdateState.Ready)?.update ?: return
        _state.value = UpdateState.Installing(update)
        scope.launch {
            runCatching { installer.install(fileFor(update)) }.onFailure {
                if (it is CancellationException) throw it
                installFailed(cancelledByUser = false)
            }
        }
    }

    private fun fileFor(update: AppUpdate) = File(directory, "nook-${update.versionCode}.apk")

    /** The checksum tells a finished download from one that was cut off. Android itself checks who signed the app. */
    private fun isComplete(update: AppUpdate): Boolean {
        val file = fileFor(update)
        if (!file.isFile || file.length() != update.sizeBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(update.sha256, ignoreCase = true)
    }

    companion object {
        const val CHECK_EVERY_MS = 6 * 60 * 60_000L
        const val AWAY_MS = 2 * 60_000L
    }
}
