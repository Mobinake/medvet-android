package com.medvet.android.feature.search

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.SessionState
import com.medvet.android.data.local.AnimalSearchRow
import com.medvet.android.data.local.AppointmentSearchRow
import com.medvet.android.data.local.ClientSearchRow
import com.medvet.android.data.local.SearchDao
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.data.remote.dto.SearchItemDto
import com.medvet.android.data.remote.dto.SearchResultDto
import com.medvet.android.testing.FakeAuthGateway
import com.medvet.android.testing.FakeMedVetApi
import java.io.IOException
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
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeSearchDao()
    private val api = FakeMedVetApi()
    private val auth = FakeAuthGateway()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        auth.state.value = SessionState.LoggedIn(
            UserAccount(
                id = 1,
                username = "user",
                email = null,
                fullName = "User",
                role = UserRole.RECEPCION,
                isActive = true,
                permissions = setOf(
                    Permissions.CLIENT_VIEW,
                    Permissions.ANIMAL_VIEW,
                    Permissions.APPOINTMENT_VIEW,
                ),
            ),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = SearchViewModel(dao, api, auth, SavedStateHandle())

    @Test
    fun `sin conexion devuelve los resultados locales`() = runTest {
        dao.clientRows = listOf(clientRow("c1", "Ana"))
        api.searchError = IOException("sin red")
        val viewModel = viewModel()

        viewModel.onQueryChange("ana")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1"), state.hits.map { it.localId })
        assertTrue(state.offline)
        assertFalse(state.searching)
        assertEquals(listOf("ana"), api.searchQueries)
    }

    @Test
    fun `con conexion suma el remoto sin repetir el local`() = runTest {
        dao.clientRows = listOf(clientRow("c1", "Ana", serverId = 5))
        api.searchResult = SearchResultDto(
            q = "ana",
            clients = listOf(SearchItemDto(5, "client", "Ana", ""), SearchItemDto(6, "client", "Ana María", "")),
        )
        val viewModel = viewModel()

        viewModel.onQueryChange("ana")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(2, state.hits.size)
        assertEquals("c1", state.hits.first().localId)
        assertEquals(6, state.hits.last().serverId)
        assertFalse(state.offline)
    }

    @Test
    fun `sin permiso de clientes no se buscan clientes locales`() = runTest {
        dao.clientRows = listOf(clientRow("c1", "Ana"))
        dao.animalRows = listOf(animalRow("a1", "Anita"))
        auth.state.value = SessionState.LoggedIn(
            UserAccount(
                id = 2,
                username = "vet",
                email = null,
                fullName = "Vet",
                role = UserRole.VETERINARIO,
                isActive = true,
                permissions = setOf(Permissions.ANIMAL_VIEW),
            ),
        )
        api.searchError = IOException("sin red")
        val viewModel = viewModel()

        viewModel.onQueryChange("an")
        advanceUntilIdle()

        val kinds = viewModel.state.value.hits.map { it.kind }
        assertEquals(listOf(SearchKind.ANIMAL), kinds)
    }

    @Test
    fun `el remoto sin copia local no navega`() = runTest {
        dao.clientRows = listOf(clientRow("c9", "Ana", serverId = 5))
        val viewModel = viewModel()
        val remote = SearchHit(SearchKind.CLIENT, "Ana", "", serverId = 99)

        assertEquals(null, viewModel.resolve(remote))
        assertEquals(SearchTarget(SearchKind.CLIENT, "c9"), viewModel.resolve(remote.copy(serverId = 5)))
    }

    @Test
    fun `un error de servidor muestra el mensaje generico y conserva lo local`() = runTest {
        dao.clientRows = listOf(clientRow("c1", "Ana"))
        api.searchError = ApiFailure.Forbidden()
        val viewModel = viewModel()

        viewModel.onQueryChange("ana")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1"), state.hits.map { it.localId })
        assertFalse(state.offline)
        assertEquals(com.medvet.android.R.string.error_forbidden, state.errorRes)
    }

    private fun clientRow(localId: String, name: String, serverId: Int? = null) = ClientSearchRow(
        localId = localId,
        serverId = serverId,
        name = name,
        cedula = "",
        email = null,
        phone = "",
        cellphone = "",
        city = "",
    )

    private fun animalRow(localId: String, name: String) = AnimalSearchRow(
        localId = localId,
        serverId = null,
        name = name,
        ownerName = "Ana",
        specieName = "Canino",
        breedName = "Mestizo",
    )
}

private class FakeSearchDao : SearchDao {
    var clientRows: List<ClientSearchRow> = emptyList()
    var animalRows: List<AnimalSearchRow> = emptyList()
    var appointmentRows: List<AppointmentSearchRow> = emptyList()

    override suspend fun clients(term: String, limit: Int): List<ClientSearchRow> =
        clientRows.filter { it.name.contains(term, ignoreCase = true) }.take(limit)

    override suspend fun animals(term: String, limit: Int): List<AnimalSearchRow> =
        animalRows.filter { it.name.contains(term, ignoreCase = true) }.take(limit)

    override suspend fun appointments(term: String, limit: Int): List<AppointmentSearchRow> =
        appointmentRows.filter { it.consultationTypeName.contains(term, ignoreCase = true) }.take(limit)

    override suspend fun clientLocalId(serverId: Int): String? =
        clientRows.firstOrNull { it.serverId == serverId }?.localId

    override suspend fun animalLocalId(serverId: Int): String? =
        animalRows.firstOrNull { it.serverId == serverId }?.localId

    override suspend fun appointmentLocalId(serverId: Int): String? =
        appointmentRows.firstOrNull { it.serverId == serverId }?.localId
}
