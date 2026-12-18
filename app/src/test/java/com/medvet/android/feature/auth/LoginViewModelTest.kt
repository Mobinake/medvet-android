package com.medvet.android.feature.auth

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.data.local.LocalDataCleaner
import com.medvet.android.testing.FakeSyncStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
class LoginViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private val usuario = "u" + UUID.randomUUID().toString().replace("-", "").take(8)
    private val clave = UUID.randomUUID().toString()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `login exitoso limpia el error y la contrasena`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.success(Unit))
        val viewModel = viewModel(gateway, SavedStateHandle())

        viewModel.onUsernameChange(usuario)
        viewModel.onPasswordChange(clave)
        viewModel.submit()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.submitting)
        assertNull(state.error)
        assertEquals("", state.password)
        assertEquals(usuario to clave, gateway.lastCredentials)
    }

    @Test
    fun `401 se traduce a credenciales invalidas`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.failure(ApiFailure.InvalidCredentials()))
        val viewModel = viewModel(gateway, SavedStateHandle())

        viewModel.onUsernameChange(usuario)
        viewModel.onPasswordChange(clave + "x")
        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.error is ApiFailure.InvalidCredentials)
        assertFalse(viewModel.uiState.value.submitting)
    }

    @Test
    fun `429 se traduce a cuenta bloqueada`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.failure(ApiFailure.LockedOut(120)))
        val viewModel = viewModel(gateway, SavedStateHandle())

        viewModel.onUsernameChange(usuario)
        viewModel.onPasswordChange(clave + "x")
        viewModel.submit()
        advanceUntilIdle()

        val error = viewModel.uiState.value.error
        assertTrue(error is ApiFailure.LockedOut)
        assertEquals(120, (error as ApiFailure.LockedOut).retryAfterSeconds)
    }

    @Test
    fun `campos vacios no llaman al backend`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.success(Unit))
        val viewModel = viewModel(gateway, SavedStateHandle())

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.missingFields)
        assertNull(gateway.lastCredentials)
    }

    @Test
    fun `el usuario sobrevive a process death via SavedStateHandle`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = viewModel(FakeAuthGateway(Result.success(Unit)), handle)
        first.onUsernameChange(usuario)

        val recreated = viewModel(FakeAuthGateway(Result.success(Unit)), handle)

        assertEquals(usuario, recreated.uiState.value.username)
    }

    @Test
    fun `signup abierto habilita configurar clinica nueva`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.success(Unit), signupStatus = Result.success(true))
        val viewModel = viewModel(gateway, SavedStateHandle())
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.signupOpen)
        assertEquals(1, gateway.signupOpenCalls)
    }

    @Test
    fun `signup cerrado oculta configurar clinica nueva`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(Result.success(Unit), signupStatus = Result.success(false))
        val viewModel = viewModel(gateway, SavedStateHandle())
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.signupOpen)
    }

    @Test
    fun `fallo al consultar signup lo trata como cerrado`() = runTest(dispatcher) {
        val gateway = FakeAuthGateway(
            Result.success(Unit),
            signupStatus = Result.failure(ApiFailure.Network(java.io.IOException("offline"))),
        )
        val viewModel = viewModel(gateway, SavedStateHandle())
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.signupOpen)
    }

    @Test
    fun `cambio de host limpia el estado de sincronizacion`() = runTest(dispatcher) {
        val syncState = FakeSyncStateStore()
        syncState.setLastClientsSync("2026-12-01T10:00:00Z")
        syncState.setLastAnimalsSync("2026-12-02T10:00:00Z")
        val viewModel = viewModel(FakeAuthGateway(Result.success(Unit)), SavedStateHandle(), syncState)

        viewModel.onServerUrlChange("https://otro.medvet.local/")
        viewModel.saveServerUrl()
        advanceUntilIdle()

        assertEquals(1, syncState.clearCalls)
        assertNull(syncState.lastClientsSync())
        assertNull(syncState.lastAnimalsSync())
        assertTrue(viewModel.uiState.value.hostChanged)
    }
}

private fun viewModel(
    auth: AuthGateway,
    handle: SavedStateHandle,
    syncState: FakeSyncStateStore = FakeSyncStateStore(),
) = LoginViewModel(auth, FakeServerUrl(), FakeCleaner(), syncState, handle)

private class FakeServerUrl : ServerUrlStorage {
    private var url: String? = null

    override suspend fun read(): String? = url

    override suspend fun write(url: String) {
        this.url = url
    }
}

private class FakeCleaner : LocalDataCleaner {
    override suspend fun clearAll() = Unit
}

private class FakeAuthGateway(
    private val result: Result<Unit>,
    private val signupStatus: Result<Boolean> = Result.success(false),
) : AuthGateway {
    var lastCredentials: Pair<String, String>? = null
    var signupOpenCalls = 0

    override val state: StateFlow<SessionState> = MutableStateFlow(SessionState.LoggedOut)

    override suspend fun bootstrap() = Unit

    override suspend fun login(username: String, password: String): Result<Unit> {
        lastCredentials = username to password
        return result
    }

    override suspend fun signupOpen(): Result<Boolean> {
        signupOpenCalls += 1
        return signupStatus
    }

    override suspend fun signup(data: SignupData): Result<Unit> = Result.success(Unit)

    override suspend fun logout() = Unit

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun refreshProfile() = Unit

    override suspend fun overrideServerUrl(url: String): Boolean = true
}