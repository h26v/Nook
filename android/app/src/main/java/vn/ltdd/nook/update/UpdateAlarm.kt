package vn.ltdd.nook.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import vn.ltdd.nook.NookApplication
import kotlin.coroutines.resume

/**
 * A timer that also runs while the phone sleeps, and wakes it up. Main thread only, one [pause] at a time.
 * What follows the pause runs inside [UpdateAlarmReceiver], during which Android keeps the phone awake.
 */
class UpdateAlarm(context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val intent = PendingIntent.getBroadcast(context, 0, Intent(context, UpdateAlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
    private var waiting: CancellableContinuation<Unit>? = null

    /** Waits at least [millis]. Android may take somewhat longer. */
    suspend fun pause(millis: Long) = suspendCancellableCoroutine { continuation ->
        waiting = continuation
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + millis, intent)
        continuation.invokeOnCancellation {
            waiting = null
            alarms.cancel(intent)
        }
    }

    fun ring() {
        val continuation = waiting ?: return
        waiting = null
        continuation.resume(Unit)
    }
}

class UpdateAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as? NookApplication)?.updateAlarm?.ring()
    }
}
