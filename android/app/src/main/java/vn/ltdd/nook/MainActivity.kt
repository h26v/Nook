package vn.ltdd.nook

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import vn.ltdd.nook.ui.NookRoot
import vn.ltdd.nook.ui.theme.NookTheme

/** Extends AppCompatActivity to use the per-app language API (in-app language switching). */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val repository = (application as NookApplication).repository
        setContent {
            NookTheme {
                NookRoot(repository)
            }
        }
    }
}
