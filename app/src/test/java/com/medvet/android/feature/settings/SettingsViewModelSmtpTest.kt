package com.medvet.android.feature.settings

import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.testing.FakeAuthGateway
import com.medvet.android.testing.FakeLocalDataCleaner
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeServerUrlStore
import com.medvet.android.testing.FakeSyncStateStore
import com.medvet.android.testing.httpError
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelSmtpTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(): SettingsViewModel {
        val viewModel = SettingsViewModel(
            FakeAuthGateway(),
            ClinicConfigRepository(api),
            FakeServerUrlStore(),
            FakeLocalDataCleaner(),
            FakeSyncStateStore(),
        )
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `saveSmtp guarda host puerto cifrado y remitente`() = runTest(dispatcher) {
        api.clinicConfig = ClinicConfigDto(
            currencySymbol = "₲",
            pagination = 10,
            documentFooter = "Pie",
            smtpHost = "smtp.viejo.local",
        )
        val viewModel = viewModel()

        viewModel.saveSmtp(
            host = " smtp.medvet.local ",
            port = "587",
            encryption = "starttls",
            user = "clinica",
            password = "secreto",
            fromEmail = "clinica@medvet.local",
            replyToEmail = "respuestas@medvet.local",
        )
        advanceUntilIdle()

        val body = api.lastSmtpUpdate!!
        assertEquals("smtp.medvet.local", body.smtpHost)
        assertEquals(587, body.smtpPort)
        assertEquals("starttls", body.smtpEncryption)
        assertEquals("clinica", body.smtpUser)
        assertEquals("secreto", body.smtpPassword)
        assertEquals("clinica@medvet.local", body.smtpFromEmail)
        assertEquals("respuestas@medvet.local", body.smtpReplyToEmail)
        assertTrue(viewModel.uiState.value.smtpSaved)
        assertNull(viewModel.uiState.value.smtpErrorRes)
    }

    @Test
    fun `saveSmtp con puerto invalido no llega al backend`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.saveSmtp("smtp.medvet.local", "70000", "none", "", "", "a@b.c", "")
        advanceUntilIdle()

        assertNull(api.lastSmtpUpdate)
        assertFalse(viewModel.uiState.value.smtpSaved)
        assertEquals(R.string.settings_smtp_port_invalid, viewModel.uiState.value.smtpErrorRes)
    }

    @Test
    fun `saveSmtp borra la password solo cuando se pide explicitamente`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.saveSmtp(
            host = "smtp.medvet.local",
            port = "465",
            encryption = "tls",
            user = "clinica",
            password = "",
            fromEmail = "clinica@medvet.local",
            replyToEmail = "",
            clearPassword = true,
        )
        advanceUntilIdle()

        assertEquals("", api.lastSmtpUpdate?.smtpPassword)
    }

    @Test
    fun `testSmtp en exito marca conexion correcta`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.testSmtp("prueba@medvet.local")
        advanceUntilIdle()

        assertEquals("prueba@medvet.local", api.testSmtpCalls.single()?.toEmail)
        assertTrue(viewModel.uiState.value.smtpTestPassed)
        assertFalse(viewModel.uiState.value.smtpTesting)
        assertNull(viewModel.uiState.value.smtpTestError)
    }

    @Test
    fun `testSmtp con 502 deja el error y no marca exito`() = runTest(dispatcher) {
        api.testSmtpError = httpError(
            502,
            """{"detail":"No se pudo enviar","code":"SMTP_SEND_FAILED"}""",
        )
        val viewModel = viewModel()

        viewModel.testSmtp(null)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.smtpTestPassed)
        assertFalse(state.smtpTesting)
        assertEquals("SMTP_SEND_FAILED", (state.smtpTestError as ApiFailure.Server).code)
    }
}
