package com.medvet.android.core.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.medvet.android.core.security.CryptoManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.sessionDataStore by preferencesDataStore(name = "medvet_session")

data class StoredSession(
    val accessToken: String,
    val refreshToken: String,
    val userJson: String,
)

@Singleton
class SessionStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val crypto: CryptoManager,
) {
    private companion object {
        val ACCESS_KEY = stringPreferencesKey("access_token")
        val REFRESH_KEY = stringPreferencesKey("refresh_token")
        val USER_KEY = stringPreferencesKey("user")
    }

    suspend fun read(): StoredSession? {
        val prefs = context.sessionDataStore.data.first()
        val access = prefs[ACCESS_KEY]?.let(crypto::decrypt) ?: return null
        val refresh = prefs[REFRESH_KEY]?.let(crypto::decrypt) ?: return null
        val user = prefs[USER_KEY]?.let(crypto::decrypt) ?: return null
        return StoredSession(accessToken = access, refreshToken = refresh, userJson = user)
    }

    suspend fun write(session: StoredSession) {
        context.sessionDataStore.edit { prefs ->
            prefs[ACCESS_KEY] = crypto.encrypt(session.accessToken)
            prefs[REFRESH_KEY] = crypto.encrypt(session.refreshToken)
            prefs[USER_KEY] = crypto.encrypt(session.userJson)
        }
    }

    suspend fun updateTokens(session: StoredSession) {
        context.sessionDataStore.edit { prefs ->
            prefs[ACCESS_KEY] = crypto.encrypt(session.accessToken)
            prefs[REFRESH_KEY] = crypto.encrypt(session.refreshToken)
        }
    }

    suspend fun clear() {
        context.sessionDataStore.edit { it.clear() }
    }
}
