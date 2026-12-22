package vn.ltdd.nook.data

/**
 * Remembers who is signed in, so a cold start can open the inbox at once instead of waiting for the server.
 * Holds the last known profile only; it says nothing about whether the session is still valid.
 */
interface ProfileStore {
    suspend fun loadProfile(): User?

    /** @param user null forgets the profile (signed out). */
    suspend fun saveProfile(user: User?)
}
