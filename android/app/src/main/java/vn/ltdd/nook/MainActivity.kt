package vn.ltdd.nook

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import vn.ltdd.nook.ui.LocalAppServices
import vn.ltdd.nook.ui.NookRoot
import vn.ltdd.nook.ui.theme.NookTheme

/** Extends AppCompatActivity to use the per-app language API (in-app language switching). */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as NookApplication
        handle(intent)
        // A ringing or ongoing call may show over the lock screen and wake it; nothing else may.
        app.services.calls?.let { calls ->
            lifecycleScope.launch {
                calls.inCall.collect { inCall ->
                    if (Build.VERSION.SDK_INT >= 27) {
                        setShowWhenLocked(inCall)
                        setTurnScreenOn(inCall)
                    }
                }
            }
        }
        setContent {
            NookTheme {
                CompositionLocalProvider(LocalAppServices provides app.services) {
                    NookRoot(app.repository)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A tapped message notification carries the conversation to open; one about friends asks for that tab. */
    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_FRIENDS, false) == true) {
            intent.removeExtra(EXTRA_FRIENDS)
            (application as NookApplication).services.openFriendsRequests.value = true
        }
        val id = intent?.getStringExtra(EXTRA_CONVERSATION_ID) ?: return
        intent.removeExtra(EXTRA_CONVERSATION_ID)
        (application as NookApplication).services.openChatRequests.value = id
    }

    companion object {
        const val EXTRA_CONVERSATION_ID = "conversationId"
        const val EXTRA_FRIENDS = "friends"
    }
}
