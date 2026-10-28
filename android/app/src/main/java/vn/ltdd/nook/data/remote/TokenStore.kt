package vn.ltdd.nook.data.remote

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

data class Tokens(val access: String, val refresh: String)

/**
 * Holds the signed-in user's tokens. [current] is read on OkHttp threads (interceptor, authenticator),
 * so implementations keep an in-memory copy next to the persisted one.
 */
interface TokenStore {
    val current: Tokens?
    suspend fun load(): Tokens?
    fun save(tokens: Tokens?)
}

class MemoryTokenStore(initial: Tokens? = null) : TokenStore {
    @Volatile
    override var current: Tokens? = initial
        private set

    override suspend fun load(): Tokens? = current

    override fun save(tokens: Tokens?) {
        current = tokens
    }
}

private val Context.tokenDataStore by preferencesDataStore(name = "auth")

/** Persists tokens with Jetpack DataStore so the user stays signed in across app restarts. */
class DataStoreTokenStore(private val context: Context) : TokenStore {
    private val accessKey = stringPreferencesKey("access")
    private val refreshKey = stringPreferencesKey("refresh")

    @Volatile
    override var current: Tokens? = null
        private set

    override suspend fun load(): Tokens? {
        val prefs = context.tokenDataStore.data.first()
        val access = prefs[accessKey]
        val refresh = prefs[refreshKey]
        current = if (access != null && refresh != null) Tokens(access, refresh) else null
        return current
    }

    override fun save(tokens: Tokens?) {
        current = tokens
        // Also called from the OkHttp authenticator thread; a short blocking write keeps saves in order.
        runBlocking {
            context.tokenDataStore.edit { prefs ->
                if (tokens == null) {
                    prefs.clear()
                } else {
                    prefs[accessKey] = tokens.access
                    prefs[refreshKey] = tokens.refresh
                }
            }
        }
    }
}
