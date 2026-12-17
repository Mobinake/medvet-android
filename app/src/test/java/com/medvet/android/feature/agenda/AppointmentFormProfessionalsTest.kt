package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.SessionState
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.data.remote.dto.UserPageDto
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.UsersRepository
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeAuthGateway
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.httpError
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentFormProfessionalsTest {
    private val dispatcher = StandardTestDispatcher()
    private val appointmentDao = FakeAppointmentDao()
    private val animalDao = FakeAnimalDao()
    private val pendingOps = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val repository = AppointmentRepository(appointmentDao, pendingOps, scheduler, api)
    private val animals = AnimalRepository(animalDao, pendingOps, scheduler, api)
    private val users = UsersRepository(api)
    private val auth = FakeAuthGateway()
    private val day = LocalDate.of(2026, 12, 9)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun at(hour: Int, minute: Int = 0): Long =
        day.atTime(LocalTime.of(hour, minute))
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun account(permissions: Set<String>) = UserAccount(
        id = 1,
        username = "recepcion",
        email = null,
        fullName = "Rosa Recepción",
        role = UserRole.RECEPCION,
        isActive = true,
        permissions = permissions,
    )

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        AppointmentFormViewModel(
            repository = repository,
            animals = animals,
            savedStateHandle = handle,
            clients = null,
            users = users,
            auth = auth,
        )

    private fun animalRow() = AnimalEntity(
        localId = "animal-1",
        serverId = 3,
        ownerLocalId = "cliente-1",
        specieId = 1,
        breedId = 1,
        name = "Firulais",
        syncStatus = SyncStatus.SYNCED,
    )

    private fun usersPage() = UserPageDto(
        items = listOf(
            UserDto(id = 7, username = "dra", fullName = "Dra. Ana", role = "veterinario"),
            UserDto(id = 8, username = "rec", fullName = "Rosa Recepción", role = "recepcion"),
            UserDto(id = 9, username = "old", fullName = "Dr. Viejo", role = "veterinario", isActive = false),
            UserDto(id = 10, username = "adm", fullName = "Admin", role = "admin"),
        ),
        total = 4,
        limit = 50,
        offset = 0,
    )

    @Test
    fun `carga profesionales por nombre solo con permiso de usuarios`() = runTest(dispatcher) {
        auth.state.value = SessionState.LoggedIn(account(setOf(Permissions.USER_VIEW)))
        api.usersPage = usersPage()

        val viewModel = viewModel()
        advanceUntilIdle()

        val names = viewModel.professionals.value.map { it.fullName }
        assertEquals(listOf("Admin", "Dra. Ana"), names)
    }

    @Test
    fun `sin permiso de usuarios no consulta el endpoint y conserva el id actual`() = runTest(dispatcher) {
        auth.state.value = SessionState.LoggedIn(account(emptySet()))
        api.usersPage = usersPage()
        val handle = SavedStateHandle().apply {
            set(AppointmentDetailViewModel.KEY_LOCAL_ID, "cita-1")
        }
        appointmentDao.upsert(
            com.medvet.android.data.local.AppointmentEntity(
                localId = "cita-1",
                serverId = 10,
                animalLocalId = "animal-1",
                animalServerId = 3,
                professionalId = 7,
                consultationTypeName = "Consulta general",
                startAt = at(9),
                endAt = at(10),
                status = com.medvet.android.domain.model.AppointmentStatus.CONFIRMED,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val viewModel = viewModel(handle)
        advanceUntilIdle()

        assertTrue(api.userQueries.isEmpty())
        assertTrue(viewModel.professionals.value.isEmpty())
        assertEquals("7", viewModel.uiState.value.professionalId)
    }

    @Test
    fun `tras conflicto 409 permite ajustar horario y reintentar el guardado`() = runTest(dispatcher) {
        animalDao.upsert(animalRow())
        api.appointmentCreateError = httpError(
            409,
            """{"detail":"El horario se superpone con otra cita.","code":"CONFLICT_APPOINTMENT_OVERLAP"}""",
        )
        val handle = SavedStateHandle().apply { set("date", "2026-12-09") }
        val viewModel = viewModel(handle)
        advanceUntilIdle()
        viewModel.update { state ->
            state.copy(animalLocalId = "animal-1", startTime = "09:00", endTime = "10:00")
        }

        viewModel.save {}
        advanceUntilIdle()
        val conflict = viewModel.uiState.value.error as? ApiFailure.Conflict
        assertEquals("CONFLICT_APPOINTMENT_OVERLAP", conflict?.code)

        viewModel.dismissError()
        assertTrue(viewModel.uiState.value.error == null)
        api.appointmentCreateError = null
        viewModel.update { state -> state.copy(startTime = "11:00", endTime = "12:00") }
        viewModel.save {}
        advanceUntilIdle()

        assertEquals(2, api.appointmentCreates.size)
        assertTrue(api.appointmentCreates.last().startAt != api.appointmentCreates.first().startAt)
        assertTrue(viewModel.uiState.value.error == null)
    }
}
