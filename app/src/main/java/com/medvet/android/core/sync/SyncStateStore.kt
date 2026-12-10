package com.medvet.android.core.sync

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.syncDataStore by preferencesDataStore(name = "medvet_sync")

interface SyncStateStore {
    suspend fun lastClientsSync(): String?

    suspend fun setLastClientsSync(value: String)

    suspend fun lastAnimalsSync(): String?

    suspend fun setLastAnimalsSync(value: String)

    suspend fun lastClinicalSync(): String?

    suspend fun setLastClinicalSync(value: String)

    suspend fun clear()
}

@Singleton
class DataStoreSyncStateStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SyncStateStore {
    private companion object {
        val CLIENTS_KEY = stringPreferencesKey("clients_synced_at")
        val ANIMALS_KEY = stringPreferencesKey("animals_synced_at")
        val CLINICAL_KEY = stringPreferencesKey("clinical_synced_at")
    }

    override suspend fun lastClientsSync(): String? = context.syncDataStore.data.first()[CLIENTS_KEY]

    override suspend fun setLastClientsSync(value: String) {
        context.syncDataStore.edit { it[CLIENTS_KEY] = value }
    }

    override suspend fun lastAnimalsSync(): String? = context.syncDataStore.data.first()[ANIMALS_KEY]

    override suspend fun setLastAnimalsSync(value: String) {
        context.syncDataStore.edit { it[ANIMALS_KEY] = value }
    }

    override suspend fun lastClinicalSync(): String? = context.syncDataStore.data.first()[CLINICAL_KEY]

    override suspend fun setLastClinicalSync(value: String) {
        context.syncDataStore.edit { it[CLINICAL_KEY] = value }
    }

    override suspend fun clear() {
        context.syncDataStore.edit { preferences ->
            preferences.remove(CLIENTS_KEY)
            preferences.remove(ANIMALS_KEY)
            preferences.remove(CLINICAL_KEY)
        }
    }
}
