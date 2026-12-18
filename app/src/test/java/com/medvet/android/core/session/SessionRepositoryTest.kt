package com.medvet.android.core.session

import com.medvet.android.core.network.ApiEndpoint
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.SessionTokens
import com.medvet.android.data.remote.dto.TokenResponseDto
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeSessionDataWiper
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.MemoryServerUrlStorage
import com.medvet.android.testing.MemorySessionStorage
import com.medvet.android.testing.httpError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepositoryTest {
    private val dispatcher = StandardTestDispatcher()
    private val json = Json { ignoreUnknownKeys = true }
    private val api = FakeMedVetApi()
    private val plainApi = FakeMedVetApi()
    private val store = MemorySessionStorage()
    private val tokens = SessionTokens()
    private val serverUrls = MemoryServerUrlStorage()
    private val bus = SessionBus()
    private val wiper = FakeSessionDataWiper()
    private val sync = FakeSyncTrigger()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun repository() = SessionRepository(
        api = api,
        plainApi = plainApi,
        store = store,
        tokens = tokens,
        endpoint = ApiEndpoint(),
        serverUrlStore = serverUrls,
        json = json,
        sessionBus = bus,
        wiper = wiper,
        sync = dagger.Lazy { sync },
    )

    private fun seedSession() {
        store.stored = StoredSession(
            accessToken = "access-viejo",
            refreshToken = "refresh-viejo",
            userJson = json.encodeToString(FakeMedVetApi.defaultMe()),
        )
    }

    @Test
    fun `bootstrap sin sesion guardada deja logged out`() = runTest(dispatcher) {
        val repository = repository()

        repository.bootstrap()
        advanceUntilIdle()

        assertTrue(repository.state.value is SessionState.LoggedOut)
        assertNull(store.stored)
        assertEquals(0, api.meCalls)
    }

    @Test
    fun `bootstrap con sesion guardada y me correcto deja logged in`() = runTest(dispatcher) {
        seedSession()
        val repository = repository()

        repository.bootstrap()
        advanceUntilIdle()

        val state = repository.state.value as SessionState.LoggedIn
        assertEquals("admin", state.user.username)
        assertEquals("access-viejo", tokens.accessToken)
        assertEquals("refresh-viejo", tokens.refreshToken)
        assertTrue(store.stored?.userJson?.contains("admin") == true)
    }

    @Test
    fun `bootstrap concurrentes comparten estado y leen el store una sola vez`() = runTest(dispatcher) {
        seedSession()
        val repository = repository()

        launch { repository.bootstrap() }
        launch { repository.bootstrap() }
        advanceUntilIdle()

        val state = repository.state.value as SessionState.LoggedIn
        assertEquals("admin", state.user.username)
        assertEquals(1, store.readCalls)
        assertEquals(1, api.meCalls)
    }

    @Test
    fun `refreshProfile con 401 limpia la sesion y el store`() = runTest(dispatcher) {
        seedSession()
        val repository = repository()
        repository.bootstrap()
        advanceUntilIdle()
        api.meError = httpError(401, "{\"detail\":\"Sesión vencida\"}", "https://medvet.local/api/v1/auth/me")

        repository.refreshProfile()
        advanceUntilIdle()

        assertTrue(repository.state.value is SessionState.LoggedOut)
        assertNull(store.stored)
        assertNull(tokens.accessToken)
        assertNull(tokens.refreshToken)
        assertEquals(1, store.clearCalls)
        assertEquals(1, wiper.wipeCalls)
    }

    @Test
    fun `signupStatus con signup abierto devuelve true`() = runTest(dispatcher) {
        plainApi.signupStatusOpen = true
        val repository = repository()

        val result = repository.signupOpen()
        advanceUntilIdle()

        assertEquals(true, result.getOrNull())
        assertEquals(1, plainApi.signupStatusCalls)
    }

    @Test
    fun `login con 401 devuelve invalid credentials`() = runTest(dispatcher) {
        val repository = repository()
        plainApi.loginError = httpError(401, "{\"detail\":\"Credenciales inválidas\"}", "https://medvet.local/api/v1/auth/login")

        val result = repository.login("  admin  ", "clave-mala")
        advanceUntilIdle()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.InvalidCredentials)
        assertEquals(1, plainApi.loginCalls)
    }

    @Test
    fun `signupStatus propaga el fallo de red`() = runTest(dispatcher) {
        val repository = repository()
        plainApi.signupStatusError = java.io.IOException("offline")

        val result = repository.signupOpen()
        advanceUntilIdle()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.Network)
    }

    @Test
    fun `signup guarda la sesion devuelta y dispara el sync`() = runTest(dispatcher) {
        val repository = repository()
        api.me = FakeMedVetApi.defaultMe().copy(id = 7, username = "admin-nuevo")
        plainApi.signupResponse = TokenResponseDto(
            accessToken = "access-nuevo",
            refreshToken = "refresh-nuevo",
            user = FakeMedVetApi.defaultUser("admin-nuevo"),
        )

        val result = repository.signup(
            SignupData(
                username = "  admin-nuevo  ",
                password = "  clave-de-prueba  ",
                email = "  Admin@Clinica.test ",
                fullName = "  Admin  ",
                clinicName = "  Clínica Nueva  ",
            ),
        )
        advanceUntilIdle()

        assertTrue(result.isSuccess)
        val body = plainApi.signupBodies.single()
        assertEquals("admin-nuevo", body.username)
        assertEquals("clave-de-prueba", body.password)
        assertEquals("admin@clinica.test", body.email)
        assertEquals("Admin", body.fullName)
        assertEquals("Clínica Nueva", body.clinicName)
        assertEquals("access-nuevo", tokens.accessToken)
        assertEquals("refresh-nuevo", tokens.refreshToken)
        val state = repository.state.value as SessionState.LoggedIn
        assertEquals("admin-nuevo", state.user.username)
        assertEquals("access-nuevo", store.stored?.accessToken)
        assertEquals(1, sync.requests)
        assertEquals(1, sync.periodicRequests)
    }

    @Test
    fun `signup con 403 SIGNUP_CLOSED no deja sesion ni tokens`() = runTest(dispatcher) {
        val repository = repository()
        plainApi.signupError = httpError(
            403,
            """{"detail":"El registro público está cerrado: ya existe un usuario.","code":"SIGNUP_CLOSED"}""",
            "https://medvet.local/api/v1/auth/signup",
        )

        val result = repository.signup(SignupData("admin", "clave-de-prueba", null, "", "Clínica"))
        advanceUntilIdle()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.SignupClosed)
        assertNull(tokens.accessToken)
        assertNull(store.stored)
        assertTrue(repository.state.value is SessionState.Loading)
    }

    @Test
    fun `logout limpia tokens y store`() = runTest(dispatcher) {
        seedSession()
        val repository = repository()
        repository.bootstrap()
        advanceUntilIdle()

        repository.logout()
        advanceUntilIdle()

        assertEquals(1, api.logoutCalls)
        assertEquals("refresh-viejo", api.logoutTokens.single())
        assertNull(tokens.accessToken)
        assertNull(tokens.refreshToken)
        assertNull(store.stored)
        assertTrue(repository.state.value is SessionState.LoggedOut)
        // why: al cerrar sesion se borra Room, los cursores y los adjuntos del equipo — #48
        assertEquals(1, wiper.wipeCalls)
    }

    @Test
    fun `login dispara el sync inmediato y registra el periodico`() = runTest(dispatcher) {
        val repository = repository()

        val result = repository.login("admin", "clave")
        advanceUntilIdle()

        assertTrue(result.isSuccess)
        assertEquals(1, sync.requests)
        assertEquals(1, sync.periodicRequests)
        assertEquals(0, wiper.wipeCalls)
    }

    @Test
    fun `login con otro usuario borra los datos locales`() = runTest(dispatcher) {
        seedSession()
        val wiperSession = repository()
        wiperSession.bootstrap()
        advanceUntilIdle()
        api.me = FakeMedVetApi.defaultMe().copy(id = 99, username = "otro")

        val result = wiperSession.login("otro", "clave")
        advanceUntilIdle()

        assertTrue(result.isSuccess)
        assertEquals(1, wiper.wipeCalls)
        val state = wiperSession.state.value as SessionState.LoggedIn
        assertEquals("otro", state.user.username)
    }

    @Test
    fun `bootstrap con me correcto dispara sync y periodico`() = runTest(dispatcher) {
        seedSession()
        val repository = repository()

        repository.bootstrap()
        advanceUntilIdle()

        assertEquals(1, sync.requests)
        assertEquals(1, sync.periodicRequests)
        assertEquals(0, wiper.wipeCalls)
    }

    @Test
    fun `bootstrap con 401 borra los datos locales y limpia la sesion`() = runTest(dispatcher) {
        seedSession()
        api.meError = httpError(401, "{\"detail\":\"Sesión vencida\"}", "https://medvet.local/api/v1/auth/me")
        val repository = repository()

        repository.bootstrap()
        advanceUntilIdle()

        assertTrue(repository.state.value is SessionState.LoggedOut)
        assertNull(store.stored)
        assertNull(tokens.accessToken)
        assertNull(tokens.refreshToken)
        assertEquals(1, wiper.wipeCalls)
        assertEquals(1, store.clearCalls)
    }

    @Test
    fun `tras bootstrap con 401 el login de otro usuario no reexpone datos previos`() = runTest(dispatcher) {
        seedSession()
        api.meError = httpError(401, "{\"detail\":\"Sesión vencida\"}", "https://medvet.local/api/v1/auth/me")
        val repository = repository()
        repository.bootstrap()
        advanceUntilIdle()
        api.meError = null
        api.me = FakeMedVetApi.defaultMe().copy(id = 99, username = "otro")

        val result = repository.login("otro", "clave")
        advanceUntilIdle()

        assertTrue(result.isSuccess)
        // why: previousUserId() ya es null, pero el wipe ocurrio en bootstrap y no queda nada del
        // usuario anterior en Room ni en adjuntos — #111
        assertEquals(1, wiper.wipeCalls)
        val state = repository.state.value as SessionState.LoggedIn
        assertEquals("otro", state.user.username)
    }
}
