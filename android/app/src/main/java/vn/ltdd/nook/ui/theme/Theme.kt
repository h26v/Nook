package vn.ltdd.nook.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import vn.ltdd.nook.R

/** Dark palette: ink background, bone text, an ember accent and an iris secondary. */
object Nook {
    val Ink = Color(0xFF0A0A0E)
    val Ink2 = Color(0xFF121218)
    val Ink3 = Color(0xFF1B1B23)
    val Line = Color(0xFF2A2A34)
    val Bone = Color(0xFFF2EFE9)
    val Mist = Color(0xFF8E8C99)
    val Ember = Color(0xFFFF5A36)
    val Iris = Color(0xFF8B7BFF)
    val Sea = Color(0xFF4FD8B8)
    val Danger = Color(0xFFFF4D5E)

    /** "Fast out, soft landing" easing used for most motion. */
    val EaseOutExpo = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseInOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
}

val BeVietnamPro = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_semibold, FontWeight.SemiBold),
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
)

private fun style(size: Int, weight: FontWeight, line: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = BeVietnamPro,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

private val NookTypography = Typography(
    displayLarge = style(44, FontWeight.SemiBold, 50, -0.035),
    displayMedium = style(36, FontWeight.SemiBold, 42, -0.03),
    headlineLarge = style(30, FontWeight.SemiBold, 36, -0.025),
    headlineMedium = style(24, FontWeight.SemiBold, 30, -0.02),
    // Material uses this one for dialog titles.
    headlineSmall = style(19, FontWeight.SemiBold, 24, -0.01),
    titleLarge = style(19, FontWeight.SemiBold, 24, -0.01),
    titleMedium = style(16, FontWeight.Medium, 22),
    titleSmall = style(14, FontWeight.Medium, 20),
    bodyLarge = style(16, FontWeight.Normal, 23),
    bodyMedium = style(14, FontWeight.Normal, 20),
    bodySmall = style(12, FontWeight.Normal, 16),
    labelLarge = style(15, FontWeight.SemiBold, 20),
    labelMedium = style(12, FontWeight.Medium, 16, 0.01),
    labelSmall = style(11, FontWeight.Medium, 14, 0.02),
)

private val NookColors = darkColorScheme(
    primary = Nook.Bone,
    onPrimary = Nook.Ink,
    secondary = Nook.Ember,
    onSecondary = Nook.Ink,
    tertiary = Nook.Iris,
    background = Nook.Ink,
    onBackground = Nook.Bone,
    surface = Nook.Ink2,
    onSurface = Nook.Bone,
    surfaceVariant = Nook.Ink3,
    onSurfaceVariant = Nook.Mist,
    outline = Nook.Line,
    error = Nook.Danger,
)

@Composable
fun NookTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NookColors, typography = NookTypography, content = content)
}
