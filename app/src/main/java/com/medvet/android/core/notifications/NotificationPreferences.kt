package com.medvet.android.core.notifications

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.notificationsDataStore by preferencesDataStore(name = "medvet_notifications")

/**
 * Estado local de las notificaciones: ultima fecha avisada por tipo (dedupe diaria) y si ya se
 * pidio el permiso. No guarda contenido clinico.
 */
interface NotificationPreferences {
    suspend fun lastAppointmentsNotice(): String?

    suspend fun setLastAppointmentsNotice(date: String)

    suspend fun lastBoostersNotice(): String?

    suspend fun setLastBoostersNotice(date: String)

    suspend fun lastSyncNotice(): String?

    suspend fun setLastSyncNotice(date: String)

    suspend fun lastDocumentsNotice(): String? = null

    suspend fun setLastDocumentsNotice(date: String) = Unit

    suspend fun permissionRequested(): Boolean

    suspend fun setPermissionRequested(value: Boolean)

    suspend fun appointmentsEnabled(): Boolean = true

    suspend fun setAppointmentsEnabled(enabled: Boolean) = Unit

    suspend fun boostersEnabled(): Boolean = true

    suspend fun setBoostersEnabled(enabled: Boolean) = Unit

    suspend fun syncEnabled(): Boolean = true

    suspend fun setSyncEnabled(enabled: Boolean) = Unit

    suspend fun documentsEnabled(): Boolean = true

    suspend fun setDocumentsEnabled(enabled: Boolean) = Unit

    suspend fun clear()
}

@Singleton
class DataStoreNotificationPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : NotificationPreferences {
    private companion object {
        val APPOINTMENTS_KEY = stringPreferencesKey("last_appointments_notice")
        val BOOSTERS_KEY = stringPreferencesKey("last_boosters_notice")
        val SYNC_KEY = stringPreferencesKey("last_sync_notice")
        val DOCUMENTS_KEY = stringPreferencesKey("last_documents_notice")
        val PERMISSION_REQUESTED_KEY = booleanPreferencesKey("permission_requested")
        val APPOINTMENTS_ENABLED_KEY = booleanPreferencesKey("appointments_enabled")
        val BOOSTERS_ENABLED_KEY = booleanPreferencesKey("boosters_enabled")
        val DOCUMENTS_ENABLED_KEY = booleanPreferencesKey("documents_enabled")
        val SYNC_ENABLED_KEY = booleanPreferencesKey("sync_enabled")
    }

    override suspend fun lastAppointmentsNotice(): String? =
        context.notificationsDataStore.data.first()[APPOINTMENTS_KEY]

    override suspend fun setLastAppointmentsNotice(date: String) {
        context.notificationsDataStore.edit { it[APPOINTMENTS_KEY] = date }
    }

    override suspend fun lastBoostersNotice(): String? =
        context.notificationsDataStore.data.first()[BOOSTERS_KEY]

    override suspend fun setLastBoostersNotice(date: String) {
        context.notificationsDataStore.edit { it[BOOSTERS_KEY] = date }
    }

    override suspend fun lastSyncNotice(): String? =
        context.notificationsDataStore.data.first()[SYNC_KEY]

    override suspend fun setLastSyncNotice(date: String) {
        context.notificationsDataStore.edit { it[SYNC_KEY] = date }
    }

    override suspend fun lastDocumentsNotice(): String? =
        context.notificationsDataStore.data.first()[DOCUMENTS_KEY]

    override suspend fun setLastDocumentsNotice(date: String) {
        context.notificationsDataStore.edit { it[DOCUMENTS_KEY] = date }
    }

    override suspend fun permissionRequested(): Boolean =
        context.notificationsDataStore.data.first()[PERMISSION_REQUESTED_KEY] ?: false

    override suspend fun setPermissionRequested(value: Boolean) {
        context.notificationsDataStore.edit { it[PERMISSION_REQUESTED_KEY] = value }
    }

    override suspend fun appointmentsEnabled(): Boolean =
        context.notificationsDataStore.data.first()[APPOINTMENTS_ENABLED_KEY] ?: true

    override suspend fun setAppointmentsEnabled(enabled: Boolean) {
        context.notificationsDataStore.edit { it[APPOINTMENTS_ENABLED_KEY] = enabled }
    }

    override suspend fun boostersEnabled(): Boolean =
        context.notificationsDataStore.data.first()[BOOSTERS_ENABLED_KEY] ?: true

    override suspend fun setBoostersEnabled(enabled: Boolean) {
        context.notificationsDataStore.edit { it[BOOSTERS_ENABLED_KEY] = enabled }
    }

    override suspend fun syncEnabled(): Boolean =
        context.notificationsDataStore.data.first()[SYNC_ENABLED_KEY] ?: true

    override suspend fun setSyncEnabled(enabled: Boolean) {
        context.notificationsDataStore.edit { it[SYNC_ENABLED_KEY] = enabled }
    }

    override suspend fun documentsEnabled(): Boolean =
        context.notificationsDataStore.data.first()[DOCUMENTS_ENABLED_KEY] ?: true

    override suspend fun setDocumentsEnabled(enabled: Boolean) {
        context.notificationsDataStore.edit { it[DOCUMENTS_ENABLED_KEY] = enabled }
    }

    override suspend fun clear() {
        context.notificationsDataStore.edit { preferences ->
            preferences.remove(APPOINTMENTS_KEY)
            preferences.remove(BOOSTERS_KEY)
            preferences.remove(SYNC_KEY)
            preferences.remove(DOCUMENTS_KEY)
            preferences.remove(PERMISSION_REQUESTED_KEY)
            preferences.remove(APPOINTMENTS_ENABLED_KEY)
            preferences.remove(BOOSTERS_ENABLED_KEY)
            preferences.remove(DOCUMENTS_ENABLED_KEY)
            preferences.remove(SYNC_ENABLED_KEY)
        }
    }
}
