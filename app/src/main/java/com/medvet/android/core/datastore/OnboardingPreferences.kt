package com.medvet.android.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.medvet.android.domain.model.UserRole
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.onboardingDataStore by preferencesDataStore(name = "medvet_onboarding")

private const val UNKNOWN_ROLE = "unknown"

internal fun onboardingKey(role: UserRole?): String = "onboarding_v1_${role?.wire ?: UNKNOWN_ROLE}"

interface OnboardingPreferences {
    suspend fun isCompleted(role: UserRole?): Boolean

    suspend fun markCompleted(role: UserRole?)

    suspend fun reset(role: UserRole?)
}

@Singleton
class DataStoreOnboardingPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : OnboardingPreferences {
    override suspend fun isCompleted(role: UserRole?): Boolean =
        context.onboardingDataStore.data.first()[booleanPreferencesKey(onboardingKey(role))] ?: false

    override suspend fun markCompleted(role: UserRole?) {
        context.onboardingDataStore.edit { preferences ->
            preferences[booleanPreferencesKey(onboardingKey(role))] = true
        }
    }

    override suspend fun reset(role: UserRole?) {
        context.onboardingDataStore.edit { preferences ->
            preferences.remove(booleanPreferencesKey(onboardingKey(role)))
        }
    }
}
