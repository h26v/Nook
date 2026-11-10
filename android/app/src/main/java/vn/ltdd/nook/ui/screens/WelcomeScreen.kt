package vn.ltdd.nook.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vn.ltdd.nook.R
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.GrainOverlay
import vn.ltdd.nook.ui.components.LanguageToggle
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.drawGradientArt
import vn.ltdd.nook.ui.theme.Nook

/**
 * Welcome screen (Attention): a wide headline of at most 3 lines with a color-shifting image pill
 * inline, a word-by-word reveal paragraph, two high-contrast CTAs and an endless text marquee.
 */
@Composable
fun WelcomeScreen(onCreateAccount: () -> Unit, onSignIn: () -> Unit) {
    val enter = remember { List(4) { Animatable(0f) } }
    val words = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.forEachIndexed { i, a ->
            launch {
                delay(120L * i)
                a.animateTo(1f, tween(1100, easing = Nook.EaseOutExpo))
            }
        }
        delay(450)
        words.animateTo(1f, tween(1900, easing = LinearEasing))
    }

    MeshBackground(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > 600.dp
            Column(Modifier.fillMaxSize()) {
                // Minimal split navigation: logo on the left, language switch on the right.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Wordmark()
                    Spacer(Modifier.weight(1f))
                    LanguageToggle()
                }

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Spacer(Modifier.height(if (wide) 8.dp else 24.dp))
                    HeroTitle(
                        wide = wide,
                        modifier = Modifier
                            .widthIn(max = 860.dp)
                            .fillMaxWidth()
                            .reveal(enter[0].value),
                    )
                    Spacer(Modifier.height(22.dp))
                    WordReveal(
                        text = stringResource(R.string.welcome_body),
                        progress = words.value,
                        modifier = Modifier.widthIn(max = 520.dp).reveal(enter[1].value),
                    )
                    Spacer(Modifier.height(if (wide) 28.dp else 40.dp))
                    val buttons = @Composable { mod: Modifier ->
                        NookButton(stringResource(R.string.cta_create_account), onCreateAccount, mod, tone = ButtonTone.Light)
                        NookButton(stringResource(R.string.cta_sign_in), onSignIn, mod, tone = ButtonTone.Ghost)
                    }
                    if (wide) {
                        Row(Modifier.reveal(enter[2].value), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            buttons(Modifier)
                        }
                    } else {
                        Column(
                            Modifier.widthIn(max = 420.dp).fillMaxWidth().reveal(enter[2].value),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) { buttons(Modifier.fillMaxWidth()) }
                    }
                    Spacer(Modifier.height(24.dp))
                }

                Marquee(Modifier.reveal(enter[3].value).padding(bottom = if (wide) 14.dp else 22.dp))
            }
        }
    }
}

private fun Modifier.reveal(p: Float) = graphicsLayer {
    alpha = p
    translationY = (1f - p) * 48f
}

@Composable
private fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(26.dp)) {
            // Arch logo drawn with strokes instead of an image so it always stays crisp.
            val w = size.width
            val stroke = w * 0.16f
            drawArc(
                color = Nook.Bone,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(w - stroke, w - stroke),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
            )
            drawLine(Nook.Bone, androidx.compose.ui.geometry.Offset(stroke / 2, w / 2), androidx.compose.ui.geometry.Offset(stroke / 2, w), stroke)
            drawLine(Nook.Bone, androidx.compose.ui.geometry.Offset(w - stroke / 2, w / 2), androidx.compose.ui.geometry.Offset(w - stroke / 2, w), stroke)
            drawCircle(Nook.Ember, radius = w * 0.13f, center = androidx.compose.ui.geometry.Offset(w / 2, w * 0.72f))
        }
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            color = Nook.Bone,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun HeroTitle(wide: Boolean, modifier: Modifier = Modifier) {
    val style = if (wide) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displayMedium
    val transition = rememberInfiniteTransition(label = "pillHue")
    val hue by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing)),
        label = "hue",
    )
    val text = buildAnnotatedString {
        append(stringResource(R.string.welcome_title_lead))
        append(" ")
        appendInlineContent("pill", "[image]")
        append(" ")
        withStyle(SpanStyle(color = Nook.Mist)) { append(stringResource(R.string.welcome_title_tail)) }
    }
    val inline = mapOf(
        "pill" to InlineTextContent(Placeholder(2.3.em, 0.92.em, PlaceholderVerticalAlign.TextCenter)) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(percent = 50))) {
                Canvas(Modifier.fillMaxSize()) { drawGradientArt(hue + 10f) }
                GrainOverlay(Modifier.fillMaxSize(), alpha = 0.08f)
            }
        },
    )
    Text(
        text = text,
        inlineContent = inline,
        style = style,
        color = Nook.Bone,
        textAlign = TextAlign.Center,
        maxLines = 3,
        modifier = modifier,
    )
}

/** Word-by-word reveal: each word's opacity goes from 0.12 to 1 in order. */
@Composable
private fun WordReveal(text: String, progress: Float, modifier: Modifier = Modifier) {
    val parts = remember(text) { text.split(" ") }
    val annotated = buildAnnotatedString {
        parts.forEachIndexed { i, word ->
            val local = (progress * parts.size - i).coerceIn(0f, 1f)
            withStyle(SpanStyle(color = Nook.Bone.copy(alpha = 0.12f + 0.78f * local))) { append(word) }
            if (i < parts.lastIndex) append(" ")
        }
    }
    Text(annotated, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = modifier)
}

@Composable
private fun Marquee(modifier: Modifier = Modifier) {
    val words = stringArrayResource(R.array.marquee_words)
    Row(
        modifier
            .fillMaxWidth()
            .basicMarquee(iterations = Int.MAX_VALUE, velocity = 36.dp, repeatDelayMillis = 0, initialDelayMillis = 0),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(2) {
            words.forEach { w ->
                Text(w, style = MaterialTheme.typography.headlineMedium, color = Nook.Bone.copy(alpha = 0.22f), maxLines = 1)
                Box(
                    Modifier
                        .padding(horizontal = 22.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .graphicsLayer { alpha = 0.9f }
                        .then(Modifier),
                ) {
                    Canvas(Modifier.fillMaxSize()) { drawCircle(Nook.Ember) }
                }
            }
        }
    }
}
