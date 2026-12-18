package com.medvet.android.feature.settings

import com.medvet.android.testing.FakeServerUrlStore
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.domain.model.ClinicProfile
import com.medvet.android.testing.FakeAuthGateway
import com.medvet.android.testing.FakeLocalDataCleaner
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSyncStateStore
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
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private val auth = FakeAuthGateway()
    private val cleaner = FakeLocalDataCleaner()
    private val syncState = FakeSyncStateStore()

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
            auth,
            ClinicConfigRepository(api),
            FakeServerUrlStore(),
            cleaner,
            syncState,
        )
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `saveClinic con pagination cero acota a uno`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.saveClinic("₲", "0", "Pie")
        advanceUntilIdle()

        assertEquals(1, api.lastClinicUpdate?.pagination)
        assertEquals("₲", api.lastClinicUpdate?.currencySymbol)
        assertTrue(viewModel.uiState.value.clinicSaved)
        assertEquals(1, viewModel.uiState.value.clinic?.pagination)
    }

    @Test
    fun `saveClinic con pagination quinientos acota a cien`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.saveClinic("₲", "500", "Pie")
        advanceUntilIdle()

        assertEquals(100, api.lastClinicUpdate?.pagination)
        assertEquals(100, viewModel.uiState.value.clinic?.pagination)
    }

    @Test
    fun `saveClinic envia el perfil institucional y bancario`() = runTest(dispatcher) {
        val viewModel = viewModel()
        val profile = ClinicProfile(
            commercialName = "MedVet Centro",
            legalName = "Centro Veterinario S.A.",
            taxId = "80012345-6",
            address = "Avda. España 1234",
            phone = "+595 21 123 456",
            whatsApp = "+595 981 111 222",
            contactEmail = "contacto@medvet.local",
            bankName = "Banco Uno",
            bankAccountName = "Centro Veterinario S.A.",
            bankAccountNumber = "1234567890",
            bankIban = "PY00-0000",
            bankAlias = "medvet.centro",
        )

        viewModel.saveClinic("₲", "25", "Pie nuevo", profile)
        advanceUntilIdle()

        val body = api.lastClinicUpdate
        assertEquals("MedVet Centro", body?.commercialName)
        assertEquals("Centro Veterinario S.A.", body?.legalName)
        assertEquals("80012345-6", body?.taxId)
        assertEquals("Avda. España 1234", body?.address)
        assertEquals("+595 21 123 456", body?.phone)
        assertEquals("+595 981 111 222", body?.whatsapp)
        assertEquals("contacto@medvet.local", body?.contactEmail)
        assertEquals("Banco Uno", body?.bankName)
        assertEquals("Centro Veterinario S.A.", body?.bankAccountName)
        assertEquals("1234567890", body?.bankAccountNumber)
        assertEquals("PY00-0000", body?.bankIban)
        assertEquals("medvet.centro", body?.bankAlias)
        assertEquals(25, body?.pagination)
        assertEquals("MedVet Centro", viewModel.uiState.value.clinic?.profile?.commercialName)
        assertTrue(viewModel.uiState.value.clinicSaved)
    }

    @Test
    fun `saveClinic en fallo no marca clinicSaved`() = runTest(dispatcher) {
        val viewModel = viewModel()
        api.clinicUpdateError = ApiFailure.BadRequest("Email de contacto inválido.")

        viewModel.saveClinic("₲", "10", "Pie", ClinicProfile(contactEmail = "invalido"))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.clinicSaved)
        assertTrue(state.clinicError is ApiFailure.BadRequest)
    }

    @Test
    fun `changePassword en fallo no marca passwordSaved`() = runTest(dispatcher) {
        val viewModel = viewModel()
        auth.changePasswordResult = Result.failure(
            ApiFailure.BadRequest("La contraseña actual no coincide."),
        )

        viewModel.changePassword("vieja", "nueva")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.passwordSaved)
        assertTrue(state.passwordError is ApiFailure.BadRequest)
        assertEquals(0, state.passwordSaveEvent)
        assertEquals(1, auth.changePasswordCalls)
    }

    @Test
    fun `changePassword en exito marca passwordSaved y emite evento`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.changePassword("vieja", "nueva")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.passwordSaved)
        assertNull(state.passwordError)
        assertEquals(1, state.passwordSaveEvent)
    }

    @Test
    fun `saveServerUrl limpia room sesion y estado de sincronizacion`() = runTest(dispatcher) {
        val viewModel = viewModel()
        syncState.setLastClientsSync("2026-12-01T10:00:00Z")
        syncState.setLastAnimalsSync("2026-12-02T10:00:00Z")

        viewModel.saveServerUrl("https://otro.medvet.local/")
        advanceUntilIdle()

        assertEquals("https://otro.medvet.local/", auth.overriddenUrl)
        assertEquals(1, auth.logoutCalls)
        assertEquals(1, cleaner.clearCalls)
        assertEquals(1, syncState.clearCalls)
        assertNull(syncState.lastClientsSync())
        assertNull(syncState.lastAnimalsSync())
        assertTrue(viewModel.uiState.value.serverUrlSaved)
    }

    @Test
    fun `saveServerUrl rechazado no borra datos del host anterior`() = runTest(dispatcher) {
        auth.overrideServerUrlResult = false
        val viewModel = viewModel()
        syncState.setLastClientsSync("2026-12-01T10:00:00Z")

        viewModel.saveServerUrl("http://invalido")
        advanceUntilIdle()

        assertEquals(0, auth.logoutCalls)
        assertEquals(0, cleaner.clearCalls)
        assertEquals(0, syncState.clearCalls)
        assertEquals("2026-12-01T10:00:00Z", syncState.lastClientsSync())
        assertTrue(viewModel.uiState.value.serverUrlInvalid)
    }
}
