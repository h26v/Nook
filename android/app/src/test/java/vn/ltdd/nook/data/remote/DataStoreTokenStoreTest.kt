package vn.ltdd.nook.data.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import vn.ltdd.nook.data.User

class DataStoreTokenStoreTest {
    /** Stands in for the file, which outlives each [DataStoreTokenStore] like it does across app restarts. */
    private class MemoryDataStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test
    fun `tokens and profile survive a restart and are cleared together`() = runTest {
        val file = MemoryDataStore()
        val user = User("me", "Dương", "+84901234567", hue = 22f)
        DataStoreTokenStore(file).let {
            assertNull(it.load())
            it.save(Tokens("a", "r"))
            it.saveProfile(user)
        }
        DataStoreTokenStore(file).let {
            assertEquals(Tokens("a", "r"), it.load())
            assertEquals(user, it.loadProfile())
            // Renewing the tokens keeps the profile.
            it.save(Tokens("a2", "r2"))
            assertEquals(user, it.loadProfile())
            it.save(null)
        }
        DataStoreTokenStore(file).let {
            assertNull(it.load())
            assertNull(it.loadProfile())
        }
    }
}
