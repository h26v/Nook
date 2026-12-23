package vn.ltdd.nook.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.ltdd.nook.BuildConfig
import vn.ltdd.nook.NookApplication
import java.io.File

/** True on Wi-Fi and other networks that do not cost the user data. */
fun isUnmetered(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
}

/** Installs updates of this app with Android's PackageInstaller. */
class ApkInstaller(private val context: Context) : UpdateInstaller {
    override val allowed: Boolean get() = context.packageManager.canRequestPackageInstalls()

    private val prefs = context.getSharedPreferences("nook_update", Context.MODE_PRIVATE)

    // Android lets an app update itself unattended since version 12. It can still decide to ask.
    override val silent: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && allowed && prefs.getInt(KEY_CAME_BACK, 0) == BuildConfig.VERSION_CODE

    /**
     * Android started this version right after installing it. Some phones (vivo, for one) keep apps from
     * starting by themselves and never get here; there the user has to be around for an update.
     */
    fun cameBack() = prefs.edit().putInt(KEY_CAME_BACK, BuildConfig.VERSION_CODE).apply()

    override fun askPermission() {
        val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(settings) }
    }

    override suspend fun install(apk: File) {
        // Keeps a sleeping phone awake until Android is done. Never released: success ends the app, and it times out.
        context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nook:update").acquire(AWAKE_MS)
        withContext(Dispatchers.IO) { commit(apk) }
    }

    @SuppressLint("RequestInstallPackagesPolicy") // Not a store app: this is how it updates itself.
    private fun commit(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Anything but a new version of this very app is refused.
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        // Left over from an attempt the user walked away from.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("nook", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            // Mutable, because Android adds the result to it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(result.intentSender)
        }
    }

    private companion object {
        const val KEY_CAME_BACK = "came_back"
        const val AWAKE_MS = 60_000L
    }
}

/** What Android says about an installation. Not called when it succeeds: the app is closed by then. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? NookApplication ?: return
        val updates = app.services.updates ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                val shown = confirm != null && app.foreground.visible.value &&
                    runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                updates.installNeedsUser(asked = shown)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> updates.installFailed(
                cancelledByUser = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_FAILURE_ABORTED,
            )
        }
    }
}

/** The new version is in place. Updating stopped the app, so bring the background connection back. */
class AppUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        ApkInstaller(context).cameBack()
        val app = context.applicationContext as? NookApplication ?: return
        val pending = goAsync()
        app.onUpdated { pending.finish() }
    }
}
