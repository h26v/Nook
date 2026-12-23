package vn.ltdd.nook.data

import java.text.Normalizer

/**
 * Rules for usernames: 3 to 20 characters, lower-case letters, digits and underscores, starting with a letter.
 * [normalize] and [searchTerm] must stay identical to the back end's `Usernames`.
 */
object Usernames {
    const val MAX_LENGTH = 20
    private val format = Regex("[a-z][a-z0-9_]{2,19}")
    private val searchable = Regex("[a-z0-9_]{2,20}")
    private val marks = Regex("\\p{Mn}+")

    /** Accepts "@Minh_Anh" as well as "minh_anh"; returns null if it is not a valid username. */
    fun normalize(input: String): String? = input.trim().removePrefix("@").lowercase().takeIf(format::matches)

    /**
     * Part of a username as people type it: "@Trâm", "ngoc tr" and "ngoctr" all work.
     * Returns null when it is too short to search for or contains something no username has.
     */
    fun searchTerm(input: String): String? =
        Normalizer.normalize(input.replace('Đ', 'D').replace('đ', 'd'), Normalizer.Form.NFD).replace(marks, "")
            .filterNot(Char::isWhitespace).removePrefix("@").lowercase().takeIf(searchable::matches)

    fun display(username: String): String = if (username.isEmpty()) "" else "@$username"
}
