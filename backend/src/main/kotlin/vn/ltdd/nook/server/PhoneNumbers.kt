package vn.ltdd.nook.server

/**
 * Normalizes Vietnamese mobile numbers to E.164 (+84xxxxxxxxx).
 * Must stay identical to the Android app's `data/PhoneNumbers.kt`, so a number typed on the phone
 * and the number stored on the server always match.
 */
object PhoneNumbers {
    /** Valid mobile prefixes after the leading 0 (03x, 05x, 07x, 08x, 09x). */
    private val mobilePrefixes = setOf('3', '5', '7', '8', '9')

    fun normalizeVn(input: String): String? {
        val cleaned = input.trim().replace(Regex("[\\s.\\-()]"), "")
        if (cleaned.isEmpty()) return null
        val national = when {
            cleaned.startsWith("+84") -> cleaned.removePrefix("+84")
            cleaned.startsWith("0084") -> cleaned.removePrefix("0084")
            cleaned.startsWith("84") && cleaned.length == 11 -> cleaned.removePrefix("84")
            cleaned.startsWith("0") -> cleaned.removePrefix("0")
            else -> return null
        }
        if (national.length != 9 || !national.all(Char::isDigit)) return null
        if (national.first() !in mobilePrefixes) return null
        return "+84$national"
    }
}
