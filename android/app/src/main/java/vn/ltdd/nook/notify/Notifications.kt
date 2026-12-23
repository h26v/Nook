package vn.ltdd.nook.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import vn.ltdd.nook.BuildConfig
import vn.ltdd.nook.MainActivity
import vn.ltdd.nook.NookApplication
import vn.ltdd.nook.R
import vn.ltdd.nook.call.CallManager
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.FriendNews
import vn.ltdd.nook.data.Message
import vn.ltdd.nook.data.MessageBody

/** Whether Android leaves the app out of battery optimization (Doze), which background delivery needs. */
fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(context.packageName)

/**
 * Asks to be left out of battery optimization. Some phones (vivo, Xiaomi, OPPO) also have their own
 * "background activity" switch; if the standard request is not available, the app's settings page opens instead.
 */
@SuppressLint("BatteryLife") // Background delivery without a push service needs it; the user decides.
fun requestBackgroundRun(context: Context) {
    val request = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        .setData(android.net.Uri.parse("package:" + context.packageName))
    val details = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(android.net.Uri.parse("package:" + context.packageName))
    val intent = if (isIgnoringBatteryOptimizations(context)) details else request
    runCatching { context.startActivity(intent) }.onFailure { runCatching { context.startActivity(details) } }
}

/** The "Notifications" switch in Profile, saved across restarts. */
class NotificationPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("nook_settings", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY, value).apply()
        _enabled.value = value
    }

    private companion object {
        const val KEY = "notifications"
    }
}

/**
 * Background delivery without a push service: while the user is signed in and notifications are on,
 * [RealtimeService] runs as a foreground service so the WebSocket stays open when the app is in the
 * background. New messages then show as notifications, and an incoming call rings with a full-screen
 * notification (Answer opens the call screen, Decline declines it without opening the app).
 *
 * While the app is in the foreground nothing is posted: the screens already show everything.
 */
class BackgroundNotifier(
    private val app: Application,
    private val repository: ChatRepository,
    private val calls: CallManager?,
    private val prefs: NotificationPrefs,
    private val scope: CoroutineScope,
    private val foreground: StateFlow<Boolean>,
) {
    private val manager = NotificationManagerCompat.from(app)

    fun start() {
        createChannels()

        // Keep the connection service running while signed in with notifications on. It is started while the
        // app is visible (Android forbids starting foreground services from the background) and keeps running.
        scope.launch {
            combine(repository.currentUser, prefs.enabled, foreground) { user, enabled, fg -> Triple(user != null, enabled, fg) }
                .distinctUntilChanged()
                .collect { (signedIn, enabled, foreground) ->
                    when {
                        !signedIn || !enabled -> RealtimeService.stop(app)
                        foreground -> RealtimeService.start(app)
                    }
                    if (foreground) manager.cancelAll()
                }
        }

        scope.launch {
            repository.incomingMessages.collect { message ->
                if (!foreground.value && prefs.enabled.value) showMessage(message)
            }
        }

        scope.launch {
            repository.friendNews.collect { news ->
                if (!foreground.value && prefs.enabled.value) showFriendNews(news)
            }
        }

        calls?.let { calls ->
            scope.launch {
                calls.incoming.collect { call ->
                    if (call == null) {
                        manager.cancel(CALL_ID)
                    } else if (!foreground.value && prefs.enabled.value) {
                        val caller = repository.users.value[call.fromUserId]?.name ?: app.getString(R.string.app_name)
                        val group = if (call.group) repository.conversations.value.firstOrNull { it.id == call.conversationId }?.title.orEmpty() else ""
                        showIncomingCall(call.callId, caller, group, call.video)
                    }
                }
            }
        }
    }

    /**
     * Installing an update stops the app and its service. Android lets the new version start the service again
     * from the background right after that, so messages keep arriving without opening the app.
     */
    fun resumeAfterUpdate(done: () -> Unit) {
        scope.launch {
            withTimeoutOrNull(UPDATE_RESUME_MS) { repository.sessionReady.first { it } }
            if (repository.currentUser.value != null && prefs.enabled.value) {
                RealtimeService.start(app)
                showUpdated()
            }
            done()
        }
    }

    @SuppressLint("MissingPermission") // checked by canPost()
    private fun showUpdated() {
        if (!canPost()) return
        val open = PendingIntent.getActivity(app, UPDATED_ID, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(app, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(app.getString(R.string.update_done_title, BuildConfig.VERSION_NAME))
            .setContentText(app.getString(R.string.update_done_body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify(UPDATED_ID, notification) }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, app.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, app.getString(R.string.channel_calls), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                enableVibration(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CONNECTION, app.getString(R.string.channel_connection), NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_FRIENDS, app.getString(R.string.channel_friends), NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, app.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked by canPost()
    private fun showMessage(message: Message) {
        if (!canPost()) return
        val conversation = repository.conversations.value.firstOrNull { it.id == message.conversationId }
        val sender = repository.users.value[message.senderId]?.name.orEmpty()
        val title = when {
            conversation?.isGroup == true -> conversation.title
            else -> sender
        }
        val text = when (val body = message.body) {
            is MessageBody.Text -> body.text
            is MessageBody.Photo -> app.getString(R.string.preview_photo)
            is MessageBody.Voice -> app.getString(R.string.preview_voice)
            is MessageBody.FileDoc -> body.fileName
            MessageBody.Recalled -> app.getString(R.string.message_recalled)
        }
        val shown = if (conversation?.isGroup == true) "$sender: $text" else text
        val notification = NotificationCompat.Builder(app, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(shown)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shown))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openChatIntent(message.conversationId))
            .build()
        runCatching { manager.notify(message.conversationId.hashCode(), notification) }
    }

    @SuppressLint("MissingPermission") // checked by canPost()
    private fun showFriendNews(news: FriendNews) {
        if (!canPost()) return
        // One notification per person: an answer replaces the request.
        val id = "friend-${news.user.id}".hashCode()
        val open = PendingIntent.getActivity(
            app,
            id,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_FRIENDS, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (news is FriendNews.Requested) R.string.notification_friend_request else R.string.notification_friend_accepted
        val notification = NotificationCompat.Builder(app, CHANNEL_FRIENDS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(news.user.name)
            .setContentText(app.getString(text))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    @SuppressLint("MissingPermission") // checked by canPost()
    private fun showIncomingCall(callId: String, caller: String, group: String, video: Boolean) {
        if (!canPost()) return
        val open = PendingIntent.getActivity(
            app,
            CALL_ID,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val decline = PendingIntent.getBroadcast(
            app,
            CALL_ID,
            Intent(app, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE).putExtra(CallActionReceiver.EXTRA_CALL_ID, callId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Older Android versions replace the text of a call notification, so the title has to say it all.
        val name = if (group.isEmpty()) caller else "$caller · $group"
        val person = Person.Builder().setName(name).setImportant(true).build()
        val notification = NotificationCompat.Builder(app, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(name)
            .setContentText(app.getString(if (video) R.string.call_incoming_video else R.string.call_incoming_voice))
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, decline, open).setIsVideo(video))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setFullScreenIntent(open, true)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify(CALL_ID, notification) }
    }

    private fun openChatIntent(conversationId: String): PendingIntent = PendingIntent.getActivity(
        app,
        conversationId.hashCode(),
        Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val CHANNEL_MESSAGES = "messages"
        const val CHANNEL_CALLS = "calls"
        const val CHANNEL_FRIENDS = "friends"
        const val CHANNEL_CONNECTION = "connection"
        const val CHANNEL_UPDATES = "updates"
        const val CALL_ID = 2
        const val UPDATED_ID = 3
        private const val UPDATE_RESUME_MS = 8_000L
        const val SERVICE_ID = 1
    }
}

/** Keeps the app process (and so the WebSocket) alive in the background. It does no work of its own. */
class RealtimeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, BackgroundNotifier.CHANNEL_CONNECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.connection_title))
            .setContentText(getString(R.string.connection_body))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        runCatching { ServiceCompat.startForeground(this, BackgroundNotifier.SERVICE_ID, notification, type) }
            .onFailure { stopSelf() }
        return START_STICKY
    }

    companion object {
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, RealtimeService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RealtimeService::class.java))
        }
    }
}

/** "Decline" on the incoming call notification. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DECLINE) return
        val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: return
        (context.applicationContext as? NookApplication)?.services?.calls?.decline(callId)
        NotificationManagerCompat.from(context).cancel(BackgroundNotifier.CALL_ID)
    }

    companion object {
        const val ACTION_DECLINE = "vn.ltdd.nook.action.DECLINE_CALL"
        const val EXTRA_CALL_ID = "callId"
    }
}
