package vn.ltdd.nook.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import vn.ltdd.nook.ui.theme.Nook
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/** Color derived from a hue value, used for avatars and illustrations. */
fun hueColor(hue: Float, sat: Float = 0.62f, value: Float = 0.96f): Color =
    Color.hsv(((hue % 360f) + 360f) % 360f, sat, value)

/**
 * Slowly moving mesh gradient: three soft glows drift around the screen under a fine grain
 * layer, so the color never looks flat like a stock photo.
 */
@Composable
fun MeshBackground(
    modifier: Modifier = Modifier,
    colors: List<Color> = listOf(Nook.Ember, Nook.Iris, Nook.Sea),
    intensity: Float = 0.55f,
    content: @Composable () -> Unit = {},
) {
    val transition = rememberInfiniteTransition(label = "mesh")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(26_000, easing = LinearEasing), RepeatMode.Restart),
        label = "meshPhase",
    )
    // matchParentSize: the background takes the content's size, so it also works inside scrolling columns.
    Box(modifier.clipToBounds().background(Nook.Ink)) {
        Canvas(Modifier.matchParentSize()) {
            val r = max(size.width, size.height)
            val anchors = listOf(
                Offset(0.18f + 0.10f * cos(t), 0.20f + 0.08f * sin(t)),
                Offset(0.86f + 0.08f * sin(t * 1.3f), 0.38f + 0.10f * cos(t)),
                Offset(0.42f + 0.12f * cos(t + 2f), 0.92f + 0.06f * sin(t * 0.8f)),
            )
            anchors.forEachIndexed { i, a ->
                val c = colors[i % colors.size]
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(c.copy(alpha = intensity * 0.55f), c.copy(alpha = 0f)),
                        center = Offset(a.x * size.width, a.y * size.height),
                        radius = r * 0.62f,
                    ),
                    radius = r * 0.62f,
                    center = Offset(a.x * size.width, a.y * size.height),
                )
            }
            // Radial dark wash keeps text readable on top.
            drawRect(
                Brush.radialGradient(
                    colors = listOf(Color.Transparent, Nook.Ink.copy(alpha = 0.78f)),
                    center = Offset(size.width / 2, size.height * 0.45f),
                    radius = r * 0.75f,
                ),
            )
        }
        GrainOverlay(Modifier.matchParentSize())
        content()
    }
}

/** Static grain layer, computed once per size. */
@Composable
fun GrainOverlay(modifier: Modifier = Modifier, alpha: Float = 0.06f) {
    val seed = remember { Random(42) }
    Box(
        modifier.drawWithCache {
            val count = (size.width * size.height / 900f).toInt().coerceIn(400, 5000)
            val light = List(count) { Offset(seed.nextFloat() * size.width, seed.nextFloat() * size.height) }
            val dark = List(count) { Offset(seed.nextFloat() * size.width, seed.nextFloat() * size.height) }
            onDrawBehind {
                drawPoints(light, PointMode.Points, Color.White.copy(alpha = alpha), strokeWidth = 1.6f)
                drawPoints(dark, PointMode.Points, Color.Black.copy(alpha = alpha * 1.8f), strokeWidth = 1.6f)
            }
        },
    )
}

/**
 * Abstract "photo" generated from a hue: stands in for real images in this UI build (photo messages,
 * pinned cards, the pill in the headline). Replaced by downloaded images once the back end is wired.
 */
fun DrawScope.drawGradientArt(hue: Float) {
    val base = hueColor(hue, 0.55f, 0.42f)
    drawRect(Brush.linearGradient(listOf(base, hueColor(hue + 40f, 0.7f, 0.18f))))
    drawCircle(
        Brush.radialGradient(
            listOf(hueColor(hue - 25f, 0.65f, 1f).copy(alpha = 0.9f), Color.Transparent),
            center = Offset(size.width * 0.28f, size.height * 0.3f),
            radius = max(size.width, size.height) * 0.7f,
        ),
        radius = max(size.width, size.height) * 0.7f,
        center = Offset(size.width * 0.28f, size.height * 0.3f),
    )
    drawCircle(
        Brush.radialGradient(
            listOf(hueColor(hue + 70f, 0.5f, 0.95f).copy(alpha = 0.55f), Color.Transparent),
            center = Offset(size.width * 0.85f, size.height * 0.85f),
            radius = max(size.width, size.height) * 0.55f,
        ),
        radius = max(size.width, size.height) * 0.55f,
        center = Offset(size.width * 0.85f, size.height * 0.85f),
    )
}

@Composable
fun GradientArt(hue: Float, modifier: Modifier = Modifier) {
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) { drawGradientArt(hue) }
        GrainOverlay(Modifier.fillMaxSize(), alpha = 0.07f)
    }
}
