package vn.ltdd.nook.ui.components

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.emoji2.emojipicker.EmojiPickerView
import vn.ltdd.nook.R
import vn.ltdd.nook.ui.theme.Nook

/** Replaces the selection (or inserts at the cursor) and leaves the cursor after the inserted text. */
fun TextFieldValue.insert(inserted: String): TextFieldValue = TextFieldValue(
    text = text.replaceRange(selection.min, selection.max, inserted),
    selection = TextRange(selection.min + inserted.length),
)

/**
 * Deletes the selection, or the one visible character before the cursor: many emoji are several code points long.
 * @param previousBoundary where the character that ends at the given offset starts.
 */
fun TextFieldValue.deleteBackward(previousBoundary: (text: String, offset: Int) -> Int = ::previousCharacter): TextFieldValue = when {
    !selection.collapsed -> insert("")
    selection.start == 0 -> this
    else -> copy(selection = TextRange(previousBoundary(text, selection.start), selection.start)).insert("")
}

private fun previousCharacter(text: String, offset: Int): Int =
    android.icu.text.BreakIterator.getCharacterInstance().apply { setText(text) }.preceding(offset)

/**
 * Jetpack's emoji picker (categories, recent emoji, skin tones) in the app's colors. It takes the place of the
 * keyboard, so it brings its own backspace. Lower in landscape, where the messages need the room.
 */
@Composable
fun EmojiPanel(onPick: (String) -> Unit, onBackspace: () -> Unit, modifier: Modifier = Modifier) {
    val currentOnPick by rememberUpdatedState(onPick)
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height((windowHeight * 0.4f).coerceIn(150.dp, 320.dp))
            .clip(shape)
            .background(Nook.Ink2)
            .border(1.dp, Nook.Line, shape),
    ) {
        val columns = (maxWidth / 44.dp).toInt().coerceIn(6, 18)
        AndroidView(
            factory = { context ->
                EmojiPickerView(ContextThemeWrapper(context, R.style.Theme_Nook_EmojiPicker)).apply {
                    emojiGridColumns = columns
                    setOnEmojiPickedListener { currentOnPick(it.emoji) }
                }
            },
            update = { if (it.emojiGridColumns != columns) it.emojiGridColumns = columns },
            modifier = Modifier.fillMaxSize(),
        )
        IconCircle(
            NookIcons.Backspace,
            stringResource(R.string.delete),
            onBackspace,
            size = 44.dp,
            background = Nook.Ink3,
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
        )
    }
}
