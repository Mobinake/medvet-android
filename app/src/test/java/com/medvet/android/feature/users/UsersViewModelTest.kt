package com.medvet.android.feature.users

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.repository.UsersRepository
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.testing.FakeMedVetApi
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
class UsersViewModelTest {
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

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        UsersViewModel(UsersRepository(api), handle)

    @Test
    fun `carga inicial publica los usuarios y quita loading`() = runTest(dispatcher) {
        api.usersPage = UserPageDto(
            items = listOf(
                FakeMedVetApi.defaultUser("admin"),
                FakeMedVetApi.defaultUser("veterinario").copy(id = 2, role = "veterinario"),
            ),
            total = 2,
            limit = 50,
            offset = 0,
        )

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.loading)
        assertEquals(2, state.items.size)
        assertEquals("veterinario", state.items[1].username)
        assertNull(state.error)
    }

    @Test
    fun `error de api se mapea a ApiFailure en el estado`() = runTest(dispatcher) {
        api.usersError = httpError(403, "{\"detail\":\"Permiso insuficiente.\"}", "https://medvet.local/api/v1/users")

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.loading)
        assertTrue(state.error is ApiFailure.Forbidden)
        assertEquals("Permiso insuficiente.", (state.error as ApiFailure.Forbidden).detail)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun `query con debounce persiste en SavedStateHandle y consulta despues de 300ms`() =
        runTest(dispatcher) {
            val handle = SavedStateHandle()
            val viewModel = viewModel(handle)
            advanceUntilIdle()
            assertEquals(1, api.userQueries.size)

            viewModel.onQueryChange("ana")

            assertEquals("ana", handle["query"])
            assertEquals("ana", viewModel.uiState.value.query)
            assertEquals(1, api.userQueries.size)

            dispatcher.scheduler.advanceTimeBy(299)
            assertEquals(1, api.userQueries.size)

            dispatcher.scheduler.advanceTimeBy(1)
            advanceUntilIdle()

            assertEquals(2, api.userQueries.size)
            assertEquals("ana", api.userQueries.last())
        }

    @Test
    fun `createUser avisa exito solo cuando el backend responde bien`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        val results = mutableListOf<Boolean>()

        viewModel.createUser("nuevo", "clave", "nuevo@medvet.local", "Nuevo", "recepcion") {
            results += it
        }
        advanceUntilIdle()

        assertEquals(listOf(true), results)
        assertEquals(1, api.createUserCalls)
        assertTrue(viewModel.uiState.value.saved)

        api.createUserError = httpError(422, "{\"detail\":\"El usuario ya existe\"}", "https://medvet.local/api/v1/users")
        viewModel.createUser("nuevo", "clave", null, "Nuevo", "recepcion") { results += it }
        advanceUntilIdle()

        assertEquals(listOf(true, false), results)
        assertEquals(2, api.createUserCalls)
        assertTrue(viewModel.uiState.value.error is ApiFailure.Validation)
        assertFalse(viewModel.uiState.value.saved)
    }

    @Test
    fun `updateUser avisa exito solo cuando el backend responde bien`() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        val results = mutableListOf<Boolean>()
        val user: UserDto = FakeMedVetApi.defaultUser("editar")

        viewModel.updateUser(user.id, user.email, "Nombre editado", "veterinario") { results += it }
        advanceUntilIdle()

        assertEquals(listOf(true), results)
        assertEquals(user.id, api.updatedUserId)

        api.updateUserError = httpError(404, "{\"detail\":\"Usuario inexistente\"}", "https://medvet.local/api/v1/users/99")
        viewModel.updateUser(99, null, "Nadie", "recepcion") { results += it }
        advanceUntilIdle()

        assertEquals(listOf(true, false), results)
        assertEquals(99, api.updatedUserId)
        assertTrue(viewModel.uiState.value.error is ApiFailure.NotFound)
        assertFalse(viewModel.uiState.value.saved)
    }
}
