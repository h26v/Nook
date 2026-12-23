package vn.ltdd.nook.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import vn.ltdd.nook.R
import vn.ltdd.nook.data.User
import vn.ltdd.nook.ui.theme.Nook

/** Shrinks slightly on press and springs back: tactile feedback for every clickable element. */
@Composable
fun Modifier.pressable(enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "press")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(interactionSource = source, indication = null, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
}

/**
 * Scroll-driven "scale & fade": items at the bottom edge start small (0.9) and faded, grow to 1.0
 * as they reach the middle, then dim and fade (0.35) as they drift past the top edge.
 */
fun Modifier.scrollReveal(state: LazyListState, key: Any): Modifier = graphicsLayer {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return@graphicsLayer
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat().coerceAtLeast(1f)
    val center = item.offset + item.size / 2f
    val bottomZone = viewport * 0.14f
    val enter = ((viewport - center) / bottomZone).coerceIn(0f, 1f)
    val topZone = viewport * 0.10f
    val exit = (center / topZone).coerceIn(0f, 1f)
    val s = 0.9f + 0.1f * enter
    scaleX = s
    scaleY = s
    alpha = (0.35f + 0.65f * enter) * (0.35f + 0.65f * exit)
    translationY = (1f - enter) * 24f
}

@Composable
fun Avatar(user: User?, size: Dp, modifier: Modifier = Modifier, showPresence: Boolean = true, ring: Color = Nook.Ink) {
    val hue = user?.hue ?: 0f
    Box(modifier.size(size)) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(hueColor(hue, 0.55f, 0.95f), hueColor(hue + 45f, 0.75f, 0.42f)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                user?.initials ?: "?",
                color = Color.White,
                style = TextStyle(
                    fontFamily = MaterialTheme.typography.labelLarge.fontFamily,
                    fontWeight = MaterialTheme.typography.labelLarge.fontWeight,
                    fontSize = (size.value * 0.36f).sp,
                    letterSpacing = (-0.02f).sp,
                ),
            )
        }
        if (showPresence && user?.online == true) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.3f)
                    .clip(CircleShape)
                    .background(ring)
                    .padding(size * 0.05f)
                    .clip(CircleShape)
                    .background(Nook.Sea),
            )
        }
    }
}

/** Overlapping portraits, used for group avatars and participant lists. */
@Composable
fun AvatarStack(users: List<User>, size: Dp, modifier: Modifier = Modifier, max: Int = 3, ring: Color = Nook.Ink) {
    val shown = users.take(max)
    val overlap = size * 0.26f
    Box(modifier.width(size + (size - overlap) * (shown.size - 1).coerceAtLeast(0)).height(size)) {
        shown.forEachIndexed { i, u ->
            Box(
                Modifier
                    .offset(x = (size - overlap) * i)
                    .size(size)
                    .clip(CircleShape)
                    .background(ring)
                    .padding(2.dp),
            ) { Avatar(u, size - 4.dp, showPresence = false) }
        }
    }
}

/** Compact group avatar: the group's photo, or two portraits offset diagonally inside a square. */
@Composable
fun GroupAvatar(users: List<User>, size: Dp, modifier: Modifier = Modifier, photoUrl: String? = null, ring: Color = Nook.Ink) {
    if (photoUrl != null) {
        AsyncImage(photoUrl, null, modifier.size(size).clip(CircleShape).background(Nook.Ink3), contentScale = ContentScale.Crop)
        return
    }
    val a = users.getOrNull(0)
    val b = users.getOrNull(1)
    val small = size * 0.68f
    Box(modifier.size(size)) {
        Avatar(a, small, Modifier.align(Alignment.TopStart), showPresence = false)
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(small + 3.dp)
                .clip(CircleShape)
                .background(ring)
                .padding(1.5.dp),
        ) { Avatar(b, small, showPresence = false) }
    }
}

enum class ButtonTone { Light, Ember, Ghost, Danger }

@Composable
fun NookButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ButtonTone = ButtonTone.Light,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 56.dp,
) {
    // Light background gets dark text and vice versa, so labels never disappear.
    val (bg, fg) = when (tone) {
        ButtonTone.Light -> Nook.Bone to Nook.Ink
        ButtonTone.Ember -> Nook.Ember to Nook.Ink
        ButtonTone.Ghost -> Color.White.copy(alpha = 0.06f) to Nook.Bone
        ButtonTone.Danger -> Nook.Danger to Color.White
    }
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier
            .heightIn(min = height)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg.copy(alpha = bg.alpha * alpha))
            .then(if (tone == ButtonTone.Ghost) Modifier.border(1.dp, Nook.Line, RoundedCornerShape(percent = 50)) else Modifier)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 26.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg.copy(alpha = alpha), modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = fg.copy(alpha = alpha), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun IconCircle(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    background: Color = Color.White.copy(alpha = 0.06f),
    tint: Color = Nook.Bone,
    bordered: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .then(if (bordered) Modifier.border(1.dp, Nook.Line, CircleShape) else Modifier)
            .pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.45f))
    }
}

@Composable
fun NookField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    password: Boolean = false,
    error: String? = null,
    singleLine: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    // Starts with the cursor after the text that is already there, not in front of it.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (field.text == value) field else field.copy(text = value)
    val borderColor by animateColorAsState(if (error != null) Nook.Danger else Nook.Line, label = "fieldBorder")
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Nook.Mist)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Nook.Ink3)
                .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Nook.Mist.copy(alpha = 0.6f))
                }
                BasicTextField(
                    value = shown,
                    onValueChange = {
                        field = it
                        if (it.text != value) onValueChange(it.text)
                    },
                    singleLine = singleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nook.Bone),
                    cursorBrush = SolidColor(Nook.Ember),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        AnimatedVisibility(error != null) {
            Text(
                error.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = Nook.Danger,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
            )
        }
    }
}

/** [NookField] for a username: shows the "@" and turns off the keyboard's corrections. */
@Composable
fun UsernameField(value: String, onValueChange: (String) -> Unit, label: String, error: String?, modifier: Modifier = Modifier) {
    NookField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = stringResource(R.string.hint_username),
        error = error,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Next,
        ),
        leading = { Text("@", style = MaterialTheme.typography.bodyLarge, color = Nook.Mist) },
        modifier = modifier,
    )
}

@Composable
fun SearchPill(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, RoundedCornerShape(percent = 50))
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(NookIcons.Search, null, tint = Nook.Mist, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Nook.Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nook.Bone),
                cursorBrush = SolidColor(Nook.Ember),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AnimatedVisibility(value.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
            Icon(
                NookIcons.Close,
                null,
                tint = Nook.Mist,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .clickable { onValueChange("") },
            )
        }
    }
}

data class PillTab(val icon: ImageVector, val label: String, val badge: Int = 0)

/**
 * Floating frosted pill navigation at the bottom of the screen. The selected tab expands
 * to show its label, with dark text on a light background.
 */
@Composable
fun GlassPillNav(tabs: List<PillTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Nook.Ink2.copy(alpha = 0.92f))
            .border(BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f)))), RoundedCornerShape(percent = 50))
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, tab ->
            val active = i == selected
            val bg by animateColorAsState(if (active) Nook.Bone else Color.Transparent, tween(320), label = "tabBg")
            val fg by animateColorAsState(if (active) Nook.Ink else Nook.Mist, tween(320), label = "tabFg")
            Row(
                Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(bg)
                    .pressable { onSelect(i) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Icon(tab.icon, tab.label, tint = fg, modifier = Modifier.size(21.dp))
                    if (tab.badge > 0 && !active) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-2).dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Nook.Ember),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = active,
                    enter = expandHorizontally(tween(360, easing = Nook.EaseOutExpo)) + fadeIn(),
                    exit = shrinkHorizontally(tween(260, easing = Nook.EaseOutExpo)) + fadeOut(),
                ) {
                    Text(tab.label, color = fg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .heightIn(min = 22.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(Nook.Ember)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", color = Nook.Ink, style = MaterialTheme.typography.labelSmall)
    }
}

/** Thin divider that fades out at both ends. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .drawBehind {
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Nook.Line, Nook.Line, Color.Transparent)))
            },
    )
}

/** Standard horizontal content padding for screens. */
val ScreenPadding = PaddingValues(horizontal = 22.dp)

