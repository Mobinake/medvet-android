package com.medvet.android.core.datastore

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.medvet.android.domain.model.UserRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OnboardingPreferencesTest {
    @Test
    fun `la clave de onboarding esta versionada por rol`() {
        assertEquals("onboarding_v1_admin", onboardingKey(UserRole.ADMIN))
        assertEquals("onboarding_v1_veterinario", onboardingKey(UserRole.VETERINARIO))
        assertEquals("onboarding_v1_recepcion", onboardingKey(UserRole.RECEPCION))
        assertEquals("onboarding_v1_administracion", onboardingKey(UserRole.ADMINISTRACION))
        assertEquals("onboarding_v1_unknown", onboardingKey(null))
    }

    @Test
    fun `completar un rol no marca como completado a los demas`() = runBlocking {
        val app: Application = ApplicationProvider.getApplicationContext()
        val preferences = DataStoreOnboardingPreferences(app)
        preferences.reset(UserRole.VETERINARIO)

        assertFalse(preferences.isCompleted(UserRole.VETERINARIO))
        preferences.markCompleted(UserRole.VETERINARIO)

        assertTrue(preferences.isCompleted(UserRole.VETERINARIO))
        assertFalse(preferences.isCompleted(UserRole.RECEPCION))

        preferences.reset(UserRole.VETERINARIO)
        assertFalse(preferences.isCompleted(UserRole.VETERINARIO))
    }
}
