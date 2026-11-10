package vn.ltdd.nook.ui.components

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import vn.ltdd.nook.ui.theme.Nook

/**
 * Switches language in-app with AppCompat's per-app language API. The Activity is recreated
 * with values-vi or values (English) resources; the choice is persisted automatically.
 */
object AppLanguage {
    fun set(tag: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    @Composable
    fun current(): String {
        val locales = LocalConfiguration.current.locales
        return if (!locales.isEmpty && locales[0].language == "vi") "vi" else "en"
    }
}

/** Compact pill-shaped VI / EN toggle. */
@Composable
fun LanguageToggle(modifier: Modifier = Modifier) {
    val current = AppLanguage.current()
    Row(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Nook.Line, RoundedCornerShape(percent = 50))
            .padding(4.dp),
    ) {
        listOf("vi" to "VI", "en" to "EN").forEach { (tag, label) ->
            val active = tag == current
            val bg by animateColorAsState(if (active) Nook.Bone else Color.Transparent, label = "langBg")
            Box(
                Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(bg)
                    .pressable { if (!active) AppLanguage.set(tag) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) Nook.Ink else Nook.Mist)
            }
        }
    }
}
