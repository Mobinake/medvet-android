package com.medvet.android.feature.auth

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.medvet.android.HiltTestActivity
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.di.FakeAuthGateway
import com.medvet.android.di.SessionModule
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import javax.inject.Inject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Flujo crítico instrumentado: pantalla de login con [FakeAuthGateway] en lugar del repositorio real.
 *
 * why: es el flujo más barato de instrumentar (una sola pantalla, sin navegación ni backend) y
 * cubre validación local + render del error que devuelve el repositorio — #18
 */
@HiltAndroidTest
@UninstallModules(SessionModule::class)
@RunWith(AndroidJUnit4::class)
class LoginScreenTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    @Inject
    lateinit var fakeAuth: FakeAuthGateway

    private lateinit var submitLabel: String
    private lateinit var requiredError: String
    private lateinit var credentialsError: String

    @Before
    fun setUp() {
        hiltRule.inject()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        submitLabel = context.getString(R.string.login_submit)
        requiredError = context.getString(R.string.error_required)
        credentialsError = context.getString(R.string.error_credentials)

        composeRule.setContent { LoginScreen() }
    }

    @Test
    fun submit_conCamposVacios_muestraErrorDeRequerido_yNoLlamaAlRepositorio() {
        composeRule.onNodeWithText(submitLabel).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(requiredError).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(requiredError).assertIsDisplayed()
        assertTrue(
            "la validación local no debe llegar al repositorio",
            fakeAuth.loginAttempts.isEmpty(),
        )
    }

    @Test
    fun submit_conCredencialesRechazadas_muestraElErrorDelRepositorio() {
        fakeAuth.loginResult = Result.failure(ApiFailure.InvalidCredentials())

        // why: los dos primeros campos editables de la pantalla son usuario y contraseña, en ese
        // orden de composición; el bloque debug agrega un tercero (URL) al final — #18
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("veterinario")
        composeRule.onAllNodes(hasSetTextAction())[1].performTextInput("clave-incorrecta")
        composeRule.onNodeWithText(submitLabel).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(credentialsError).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(credentialsError).assertIsDisplayed()
        assertEquals(listOf("veterinario" to "clave-incorrecta"), fakeAuth.loginAttempts.toList())
    }
}
