package vn.ltdd.nook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumbersTest {

    @Test
    fun `normalizes common input formats to E164`() {
        val expected = "+84901234567"
        listOf("0901234567", "0901 234 567", "090.123.4567", "090-123-4567", "+84 901 234 567", "84901234567", "0084901234567")
            .forEach { assertEquals("input=$it", expected, PhoneNumbers.normalizeVn(it)) }
    }

    @Test
    fun `accepts mobile prefixes 03 05 07 08 09`() {
        listOf("0351234567", "0561234567", "0771234567", "0881234567", "0991234567")
            .forEach { assertTrue("input=$it", PhoneNumbers.isValidVn(it)) }
    }

    @Test
    fun `rejects wrong length unknown prefix or letters`() {
        listOf("", "09012345", "090123456789", "0201234567", "0123456789", "09012a4567", "+1 650 555 0100")
            .forEach { assertNull("input=$it", PhoneNumbers.normalizeVn(it)) }
        assertFalse(PhoneNumbers.isValidVn("abc"))
    }

    @Test
    fun `formats numbers for domestic display`() {
        assertEquals("0901 234 567", PhoneNumbers.formatVn("+84901234567"))
        assertEquals("+1650555", PhoneNumbers.formatVn("+1650555"))
    }
}
