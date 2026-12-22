package vn.ltdd.nook.data

/**
 * Rules for usernames: 3 to 20 characters, lower-case letters, digits and underscores, starting with a letter.
 * Must stay identical to the back end's `Usernames.normalize`.
 */
object Usernames {
    const val MAX_LENGTH = 20
    private val format = Regex("[a-z][a-z0-9_]{2,19}")

    /** Accepts "@Minh_Anh" as well as "minh_anh"; returns null if it is not a valid username. */
    fun normalize(input: String): String? = input.trim().removePrefix("@").lowercase().takeIf(format::matches)

    fun display(username: String): String = if (username.isEmpty()) "" else "@$username"
}
