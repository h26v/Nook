package vn.ltdd.nook.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiInputTest {
    /** A thumbs-up with a skin tone: two code points, four chars, one visible character. */
    private val thumb = "\uD83D\uDC4D\uD83C\uDFFD"

    private fun delete(value: TextFieldValue) = value.deleteBackward { text, offset ->
        java.text.BreakIterator.getCharacterInstance().apply { setText(text) }.preceding(offset)
    }

    @Test
    fun `an emoji goes in at the cursor`() {
        val typed = TextFieldValue("ab", TextRange(1)).insert(thumb)
        assertEquals("a${thumb}b", typed.text)
        assertEquals(TextRange(5), typed.selection)
        // The next one follows it.
        assertEquals("a$thumb${thumb}b", typed.insert(thumb).text)
    }

    @Test
    fun `an emoji replaces the selection, whichever way it was made`() {
        assertEquals("a$thumb", TextFieldValue("abc", TextRange(3, 1)).insert(thumb).text)
    }

    @Test
    fun `backspace removes one whole emoji`() {
        val value = TextFieldValue("a$thumb", TextRange(5))
        assertEquals("a", delete(value).text)
        assertEquals(TextRange(1), delete(value).selection)
        assertEquals("", delete(delete(value)).text)
        assertEquals("", delete(TextFieldValue("")).text)
        assertEquals("ac", delete(TextFieldValue("abc", TextRange(1, 2))).text)
    }
}
