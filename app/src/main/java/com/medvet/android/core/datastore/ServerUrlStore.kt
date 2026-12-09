package com.medvet.android.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.settingsDataStore by preferencesDataStore(name = "medvet_settings")

@Singleton
class ServerUrlStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private companion object {
        val SERVER_URL_KEY = stringPreferencesKey("server_url")
    }

    suspend fun read(): String? = context.settingsDataStore.data.first()[SERVER_URL_KEY]

    suspend fun write(url: String) {
        context.settingsDataStore.edit { it[SERVER_URL_KEY] = url }
    }

    suspend fun clear() {
        context.settingsDataStore.edit { it.remove(SERVER_URL_KEY) }
    }
}
