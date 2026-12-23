package vn.ltdd.nook.server

import java.text.Normalizer

/**
 * Rules for usernames: 3 to 20 characters, lower-case letters, digits and underscores, starting with a letter.
 * [normalize] and [searchTerm] must stay identical to the Android app's `data/Usernames.kt`.
 */
object Usernames {
    private val format = Regex("[a-z][a-z0-9_]{2,19}")
    private val searchable = Regex("[a-z0-9_]{2,20}")
    private const val MAX_BASE = 14

    /** Accepts "@Minh_Anh" as well as "minh_anh"; returns null if it is not a valid username. */
    fun normalize(input: String): String? = input.trim().removePrefix("@").lowercase().takeIf(format::matches)

    /**
     * Part of a username as people type it: "@Trâm", "ngoc tr" and "ngoctr" all work.
     * Returns null when it is too short to search for or contains something no username has.
     */
    fun searchTerm(input: String): String? =
        withoutAccents(input).filterNot(Char::isWhitespace).removePrefix("@").lowercase().takeIf(searchable::matches)

    private fun withoutAccents(text: String): String =
        Normalizer.normalize(text.replace('Đ', 'D').replace('đ', 'd'), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Starting point for a generated username, short enough to leave room for a number after it. */
    fun baseFor(name: String): String {
        val ascii = withoutAccents(name)
            .filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
            .lowercase()
            .dropWhile(Char::isDigit)
            .take(MAX_BASE)
        return if (ascii.length < 3) "user$ascii" else ascii
    }
}
