package com.medvet.android.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.agendaDataStore by preferencesDataStore(name = "medvet_agenda")

data class AgendaPreference(val view: String = "day", val dateEpochDay: Long = 0L)

interface AgendaPreferencesStorage {
    suspend fun read(): AgendaPreference

    suspend fun write(view: String, dateEpochDay: Long)
}

@Singleton
class AgendaPreferencesStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AgendaPreferencesStorage {
    private companion object {
        val VIEW_KEY = stringPreferencesKey("agenda_view")
        val DATE_KEY = longPreferencesKey("agenda_date")
    }

    override suspend fun read(): AgendaPreference {
        val values = context.agendaDataStore.data.first()
        return AgendaPreference(
            view = values[VIEW_KEY] ?: "day",
            dateEpochDay = values[DATE_KEY] ?: 0L,
        )
    }

    override suspend fun write(view: String, dateEpochDay: Long) {
        context.agendaDataStore.edit { preferences ->
            preferences[VIEW_KEY] = view
            preferences[DATE_KEY] = dateEpochDay
        }
    }
}
