package vn.ltdd.nook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsernamesTest {
    @Test
    fun `accepts an at sign, capitals and surrounding spaces`() {
        assertEquals("minh_anh", Usernames.normalize(" @Minh_Anh "))
        assertEquals("a1_", Usernames.normalize("a1_"))
        assertEquals("a".repeat(20), Usernames.normalize("a".repeat(20)))
    }

    @Test
    fun `rejects what the server would reject`() {
        listOf("", "@", "ab", "1abc", "_abc", "minh anh", "minh.anh", "dương", "a".repeat(21), "@@minh").forEach {
            assertNull(it, Usernames.normalize(it))
        }
    }
}
