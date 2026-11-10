package vn.ltdd.nook.data

/**
 * Normalizes Vietnamese mobile numbers to E.164 (+84xxxxxxxxx) so users can be found by phone number.
 * Accepts common input styles: "0901 234 567", "090.123.4567", "+84 901234567", "84901234567".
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

    fun isValidVn(input: String): Boolean = normalizeVn(input) != null

    /** Domestic display format: +84901234567 -> "0901 234 567". */
    fun formatVn(e164: String): String {
        val national = e164.removePrefix("+84")
        if (national.length != 9) return e164
        val local = "0$national"
        return "${local.substring(0, 4)} ${local.substring(4, 7)} ${local.substring(7)}"
    }
}
