package vn.ltdd.nook

import android.os.Bundle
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
        setContent {
            NookTheme {
                CompositionLocalProvider(LocalAppServices provides app.services) {
                    NookRoot(app.repository)
                }
            }
        }
    }
}
