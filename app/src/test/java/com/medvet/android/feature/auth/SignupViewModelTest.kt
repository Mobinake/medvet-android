package com.medvet.android.feature.auth

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.testing.FakeAuthGateway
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
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SignupViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private val usuario = "u" + UUID.randomUUID().toString().replace("-", "").take(8)
    private val clave = UUID.randomUUID().toString()
    private val clinica = "Clínica " + UUID.randomUUID().toString().take(8)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun complete(viewModel: SignupViewModel) {
        viewModel.onClinicNameChange(clinica)
        viewModel.onUsernameChange(usuario)
        viewModel.onPasswordChange(clave)
    }

    @Test
    fun `signup exitoso envia los datos recortados y limpia la contrasena`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway()
        val viewModel = SignupViewModel(gateway)

        viewModel.onClinicNameChange("  $clinica  ")
        viewModel.onUsernameChange("  $usuario  ")
        viewModel.onPasswordChange("  $clave  ")
        viewModel.onFullNameChange("  Dra. Prueba  ")
        viewModel.onEmailChange("  Correo@Clinica.test  ")
        viewModel.submit()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.submitting)
        assertNull(state.error)
        assertEquals("", state.password)
        val sent = gateway.signupAttempts.single()
        assertEquals(usuario, sent.username)
        assertEquals(clave, sent.password)
        assertEquals(clinica, sent.clinicName)
        assertEquals("Dra. Prueba", sent.fullName)
        assertEquals("Correo@Clinica.test", sent.email)
    }

    @Test
    fun `campos obligatorios vacios no llaman al backend`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway()
        val viewModel = SignupViewModel(gateway)

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.missingFields)
        assertTrue(gateway.signupAttempts.isEmpty())
    }

    @Test
    fun `contrasena corta se rechaza sin llamar al backend`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway()
        val viewModel = SignupViewModel(gateway)
        complete(viewModel)
        viewModel.onPasswordChange("corta")

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.passwordTooShort)
        assertFalse(viewModel.uiState.value.missingFields)
        assertTrue(gateway.signupAttempts.isEmpty())
    }

    @Test
    fun `email con formato invalido se rechaza`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway()
        val viewModel = SignupViewModel(gateway)
        complete(viewModel)
        viewModel.onEmailChange("sin-arroba")

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.invalidEmail)
        assertTrue(gateway.signupAttempts.isEmpty())
    }

    @Test
    fun `email vacio se envia como null`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway()
        val viewModel = SignupViewModel(gateway)
        complete(viewModel)
        viewModel.onEmailChange("   ")

        viewModel.submit()
        advanceUntilIdle()

        assertNull(gateway.signupAttempts.single().email)
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `signup cerrado se expone como error de dominio`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway().apply {
            signupResult = Result.failure(ApiFailure.SignupClosed("El registro público está cerrado."))
        }
        val viewModel = SignupViewModel(gateway)
        complete(viewModel)

        viewModel.submit()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.submitting)
        assertTrue(state.error is ApiFailure.SignupClosed)
        assertEquals(clave, state.password)
    }

    @Test
    fun `error de red deja el formulario editable`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway().apply {
            signupResult = Result.failure(ApiFailure.Network(java.io.IOException("offline")))
        }
        val viewModel = SignupViewModel(gateway)
        complete(viewModel)

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.error is ApiFailure.Network)
        assertFalse(viewModel.uiState.value.submitting)
        assertEquals(usuario, viewModel.uiState.value.username)
    }
}
