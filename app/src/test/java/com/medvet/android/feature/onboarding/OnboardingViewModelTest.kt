package com.medvet.android.feature.onboarding

import com.medvet.android.core.datastore.OnboardingPreferences
import com.medvet.android.core.datastore.onboardingKey
import com.medvet.android.domain.model.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private class FakeOnboardingPreferences : OnboardingPreferences {
        val completed = mutableSetOf<String>()
        val resetKeys = mutableListOf<String>()

        override suspend fun isCompleted(role: UserRole?): Boolean = onboardingKey(role) in completed

        override suspend fun markCompleted(role: UserRole?) {
            completed += onboardingKey(role)
        }

        override suspend fun reset(role: UserRole?) {
            val key = onboardingKey(role)
            completed -= key
            resetKeys += key
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `primer ingreso del rol muestra el onboarding y al cerrarlo queda completado`() =
        runTest(dispatcher) {
            val preferences = FakeOnboardingPreferences()
            val viewModel = OnboardingViewModel(preferences)

            viewModel.bind(UserRole.VETERINARIO)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.visible)

            viewModel.dismiss()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.visible)
            assertEquals(listOf("onboarding_v1_veterinario"), preferences.completed.toList())

            viewModel.bind(UserRole.VETERINARIO)
            advanceUntilIdle()
            assertFalse(viewModel.state.value.visible)
        }

    @Test
    fun `un rol ya completado no vuelve a mostrar el onboarding`() = runTest(dispatcher) {
        val preferences = FakeOnboardingPreferences()
        preferences.completed += "onboarding_v1_recepcion"
        val viewModel = OnboardingViewModel(preferences)

        viewModel.bind(UserRole.RECEPCION)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.visible)
    }

    @Test
    fun `relanzar desde ajustes o ayuda limpia la clave y muestra de nuevo`() =
        runTest(dispatcher) {
            val preferences = FakeOnboardingPreferences()
            preferences.completed += "onboarding_v1_admin"
            val viewModel = OnboardingViewModel(preferences)
            viewModel.bind(UserRole.ADMIN)
            advanceUntilIdle()

            viewModel.restart()
            advanceUntilIdle()

            assertTrue(viewModel.state.value.visible)
            assertEquals(listOf("onboarding_v1_admin"), preferences.resetKeys)
            assertFalse(preferences.isCompleted(UserRole.ADMIN))
        }
}
