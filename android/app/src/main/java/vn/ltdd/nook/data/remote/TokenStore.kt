package vn.ltdd.nook.data.remote

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import vn.ltdd.nook.data.ProfileStore
import vn.ltdd.nook.data.User

data class Tokens(val access: String, val refresh: String)

/**
 * Holds the signed-in user's tokens. [current] is read on OkHttp threads (interceptor, authenticator),
 * so implementations keep an in-memory copy next to the persisted one. Clearing the tokens also forgets the
 * cached profile.
 */
interface TokenStore : ProfileStore {
    val current: Tokens?
    suspend fun load(): Tokens?
    fun save(tokens: Tokens?)
}

class MemoryTokenStore(initial: Tokens? = null) : TokenStore {
    @Volatile
    override var current: Tokens? = initial
        private set

    @Volatile
    private var profile: User? = null

    override suspend fun load(): Tokens? = current

    override fun save(tokens: Tokens?) {
        current = tokens
        if (tokens == null) profile = null
    }

    override suspend fun loadProfile(): User? = profile

    override suspend fun saveProfile(user: User?) {
        profile = user
    }
}

/** Session of the real back end. */
val Context.sessionDataStore by preferencesDataStore(name = "auth")

/** Session of the offline fake; separate, so switching build types never mixes the two. */
val Context.fakeSessionDataStore by preferencesDataStore(name = "auth_fake")

/** Persists the session with Jetpack DataStore so the user stays signed in across app restarts. */
class DataStoreTokenStore(private val store: DataStore<Preferences>) : TokenStore {
    private val accessKey = stringPreferencesKey("access")
    private val refreshKey = stringPreferencesKey("refresh")
    private val profileKey = stringPreferencesKey("profile")

    @Volatile
    override var current: Tokens? = null
        private set

    override suspend fun load(): Tokens? {
        val prefs = store.data.first()
        val access = prefs[accessKey]
        val refresh = prefs[refreshKey]
        current = if (access != null && refresh != null) Tokens(access, refresh) else null
        return current
    }

    override fun save(tokens: Tokens?) {
        current = tokens
        // Also called from the OkHttp authenticator thread; a short blocking write keeps saves in order.
        runBlocking {
            store.edit { prefs ->
                if (tokens == null) {
                    prefs.clear()
                } else {
                    prefs[accessKey] = tokens.access
                    prefs[refreshKey] = tokens.refresh
                }
            }
        }
    }

    override suspend fun loadProfile(): User? = store.data.first()[profileKey]
        ?.let { json -> runCatching { ApiJson.decodeFromString(User.serializer(), json) }.getOrNull() }

    override suspend fun saveProfile(user: User?) {
        store.edit { prefs ->
            if (user == null) prefs.remove(profileKey) else prefs[profileKey] = ApiJson.encodeToString(User.serializer(), user)
        }
    }
}
