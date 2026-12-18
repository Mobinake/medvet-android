package com.medvet.android.feature.dashboard

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.OnboardingTodoRepository
import com.medvet.android.data.remote.dto.TodoItemDto
import com.medvet.android.data.remote.dto.TodoListDto
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.testing.FakeAnimalDao
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeConnectivityObserver
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import java.time.Clock
import java.time.LocalDate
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
class DashboardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeAppointmentDao()
    private val animalDao = FakeAnimalDao()
    private val pending = FakePendingOpDao()
    private val repository = AppointmentRepository(dao, pending, FakeSyncTrigger(), FakeMedVetApi())
    private val animals = AnimalRepository(
        animalDao,
        pending,
        FakeSyncTrigger(),
        FakeMedVetApi(),
    )
    private val todoApi = FakeMedVetApi()
    private val todoRepository = OnboardingTodoRepository(todoApi)
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // why: el ViewModel compara contra el reloj inyectado; sin un instante fijo el resultado de
    // `next` dependia de la hora real de la corrida — #94
    private fun clockAt(date: LocalDate, hour: Long, minute: Long = 0L): Clock =
        Clock.fixed(date.atStartOfDay(zone).plusHours(hour).plusMinutes(minute).toInstant(), zone)

    private fun viewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        clock: Clock = clockAt(today, 12L),
        connectivity: FakeConnectivityObserver = FakeConnectivityObserver(),
    ) = DashboardViewModel(repository, animals, handle, clock, connectivity, todoRepository)

    private fun admin() = UserAccount(
        id = 1,
        username = "admin",
        email = null,
        fullName = "Administrador",
        role = UserRole.ADMIN,
        isActive = true,
    )

    private fun reader() = UserAccount(
        id = 4,
        username = "recepcion",
        email = null,
        fullName = "Recepción",
        role = UserRole.RECEPCION,
        isActive = true,
        permissions = setOf(Permissions.APPOINTMENT_VIEW),
    )

    private fun veterinarian(id: Int = 7) = UserAccount(
        id = id,
        username = "vet$id",
        email = null,
        fullName = "Veterinario",
        role = UserRole.VETERINARIO,
        isActive = true,
        permissions = setOf(
            Permissions.APPOINTMENT_VIEW,
            Permissions.APPOINTMENT_CHANGE,
        ),
    )

    private fun at(date: LocalDate, hour: Long): Long =
        date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + hour * 3_600_000L

    private fun row(
        localId: String,
        date: LocalDate,
        hour: Long,
        status: String,
        professionalId: Int? = null,
    ) = AppointmentEntity(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        professionalId = professionalId,
        consultationTypeName = "Consulta general",
        startAt = at(date, hour),
        endAt = at(date, hour + 1L),
        status = status,
        syncStatus = SyncStatus.SYNCED,
    )

    @Test
    fun `kpis visibles segun permisos y conteos del dia`() = runTest(dispatcher) {
        dao.upsert(row("a", today, 8L, AppointmentStatus.PENDING))
        dao.upsert(row("b", today, 9L, AppointmentStatus.CONFIRMED))
        dao.upsert(row("c", today.minusDays(1), 9L, AppointmentStatus.PENDING))

        val viewModel = viewModel()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.kpis.isEmpty())

        viewModel.applyUser(admin())
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(
            listOf("total", "pending", "confirmed", "in_consultation", "attended"),
            state.kpis.map { it.key },
        )
        assertEquals(2, state.total)
        assertEquals(2, state.kpis.first { it.key == "total" }.value)
        assertEquals(1, state.kpis.first { it.key == AppointmentStatus.PENDING }.value)
        assertEquals(1, state.kpis.first { it.key == AppointmentStatus.CONFIRMED }.value)
        assertEquals(0, state.kpis.first { it.key == AppointmentStatus.ATTENDED }.value)
        assertTrue(state.canAdd)
    }

    @Test
    fun `solo permiso de lectura muestra total y oculta gestion`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.applyUser(reader())
        advanceUntilIdle()

        assertEquals(listOf("total"), viewModel.uiState.value.kpis.map { it.key })
    }

    @Test
    fun `lista proximas como maximo ocho ordenadas por inicio`() = runTest(dispatcher) {
        animalDao.upsert(
            AnimalEntity(
                localId = "animal-1",
                serverId = 3,
                ownerLocalId = "owner-1",
                specieId = 1,
                breedId = 1,
                name = "Firulais",
            ),
        )
        val clock = clockAt(today, 12L)
        val now = clock.millis()
        (1..10).forEach { index ->
            dao.upsert(
                AppointmentEntity(
                    localId = "future-$index",
                    animalLocalId = "animal-1",
                    animalServerId = 3,
                    consultationTypeName = "Consulta general",
                    startAt = now + index * 3_600_000L,
                    endAt = now + (index + 1L) * 3_600_000L,
                    status = AppointmentStatus.PENDING,
                    syncStatus = SyncStatus.SYNCED,
                ),
            )
        }
        dao.upsert(
            AppointmentEntity(
                localId = "attended",
                animalLocalId = "animal-1",
                animalServerId = 3,
                consultationTypeName = "Consulta general",
                startAt = now + 20 * 3_600_000L,
                endAt = now + 21 * 3_600_000L,
                status = AppointmentStatus.ATTENDED,
                syncStatus = SyncStatus.SYNCED,
            ),
        )
        dao.upsert(
            AppointmentEntity(
                localId = "in-consultation",
                animalLocalId = "animal-1",
                animalServerId = 3,
                consultationTypeName = "Consulta general",
                startAt = now + 22 * 3_600_000L,
                endAt = now + 23 * 3_600_000L,
                status = AppointmentStatus.IN_CONSULTATION,
                syncStatus = SyncStatus.SYNCED,
            ),
        )
        val viewModel = viewModel(clock = clock)
        viewModel.applyUser(reader())
        advanceUntilIdle()

        val next = viewModel.uiState.value.next
        assertEquals(8, next.size)
        assertEquals("future-1", next.first().localId)
        assertEquals("Firulais", next.first().animalName)
        assertTrue(next.none { it.localId == "attended" })
        assertTrue(next.none { it.localId == "in-consultation" })
    }

    @Test
    fun `rol veterinario acota conteos y proximas a su professional id`() = runTest(dispatcher) {
        dao.upsert(row("propia", today, 8L, AppointmentStatus.PENDING, professionalId = 7))
        dao.upsert(row("ajena", today, 9L, AppointmentStatus.CONFIRMED, professionalId = 9))
        dao.upsert(
            row("sin-profesional", today, 10L, AppointmentStatus.PENDING),
        )
        dao.upsert(
            AppointmentEntity(
                localId = "proxima-propia",
                animalLocalId = "animal-1",
                animalServerId = 3,
                professionalId = 7,
                consultationTypeName = "Consulta general",
                startAt = at(today.plusDays(1), 10L),
                endAt = at(today.plusDays(1), 11L),
                status = AppointmentStatus.PENDING,
                syncStatus = SyncStatus.SYNCED,
            ),
        )
        dao.upsert(
            AppointmentEntity(
                localId = "proxima-ajena",
                animalLocalId = "animal-1",
                animalServerId = 3,
                professionalId = 9,
                consultationTypeName = "Consulta general",
                startAt = at(today.plusDays(1), 12L),
                endAt = at(today.plusDays(1), 13L),
                status = AppointmentStatus.PENDING,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val viewModel = viewModel(clock = clockAt(today, 12L))
        viewModel.applyUser(veterinarian(7))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.total)
        assertEquals(1, state.kpis.first { it.key == AppointmentStatus.PENDING }.value)
        assertEquals(0, state.kpis.first { it.key == AppointmentStatus.CONFIRMED }.value)
        assertEquals(listOf("proxima-propia"), state.next.map { it.localId })
    }

    @Test
    fun `con el reloj a las 00 30 la cita de las 08 de hoy sigue en proximas`() = runTest(dispatcher) {
        dao.upsert(row("propia", today, 8L, AppointmentStatus.PENDING, professionalId = 7))
        dao.upsert(row("ajena", today, 9L, AppointmentStatus.CONFIRMED, professionalId = 9))
        dao.upsert(
            AppointmentEntity(
                localId = "proxima-propia",
                animalLocalId = "animal-1",
                animalServerId = 3,
                professionalId = 7,
                consultationTypeName = "Consulta general",
                startAt = at(today.plusDays(1), 10L),
                endAt = at(today.plusDays(1), 11L),
                status = AppointmentStatus.PENDING,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val viewModel = viewModel(clock = clockAt(today, 0L, 30L))
        viewModel.applyUser(veterinarian(7))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        // why: a las 00:30 la cita de las 08:00 de hoy todavia es futura y entra en `next`; el test
        // anterior asumia que la corrida era despues de las 08:00 y fallaba de madrugada — #94
        assertEquals(listOf("propia", "proxima-propia"), state.next.map { it.localId })
        assertEquals(1, state.total)
    }

    @Test
    fun `indicador de pendientes sale de la cola y fecha se guarda en saved state`() = runTest(dispatcher) {
        pending.insert(
            PendingSyncOpEntity(
                id = "op-1",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "future-1",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave-1",
                createdAt = 1L,
            ),
        )
        val handle = SavedStateHandle()
        val viewModel = viewModel(handle)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.pending)

        viewModel.setDate(today.plusDays(3))
        advanceUntilIdle()

        assertEquals(today.plusDays(3).toEpochDay(), handle.get<Long>(DashboardViewModel.KEY_DATE))
        assertEquals(today.plusDays(3), viewModel.uiState.value.date)
    }

    private fun adminStaff() = UserAccount(
        id = 2,
        username = "administracion",
        email = null,
        fullName = "Administración",
        role = UserRole.ADMINISTRACION,
        isActive = true,
    )

    private fun todos(vararg completed: Pair<String, Boolean>) = TodoListDto(
        items = completed.map { (key, done) ->
            TodoItemDto(key = key, label = "Hito $key", completed = done)
        },
    )

    @Test
    fun `admin ve la checklist con los hitos pendientes`() = runTest(dispatcher) {
        todoApi.todosResult = todos(
            "clinic_profile" to false,
            "catalogs" to true,
            "invoice_series" to false,
        )
        val viewModel = viewModel()
        viewModel.applyUser(admin())
        advanceUntilIdle()

        assertEquals(1, todoApi.todosCalls)
        assertEquals(
            listOf("clinic_profile", "invoice_series"),
            viewModel.uiState.value.todos.map { it.key },
        )
    }

    @Test
    fun `administracion tambien recibe la checklist`() = runTest(dispatcher) {
        todoApi.todosResult = todos("catalogs" to false)
        val viewModel = viewModel()
        viewModel.applyUser(adminStaff())
        advanceUntilIdle()

        assertEquals(1, todoApi.todosCalls)
        assertEquals(listOf("catalogs"), viewModel.uiState.value.todos.map { it.key })
    }

    @Test
    fun `la checklist desaparece cuando todos los hitos estan completos`() = runTest(dispatcher) {
        todoApi.todosResult = todos("clinic_profile" to true, "catalogs" to true)
        val viewModel = viewModel()
        viewModel.applyUser(admin())
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.todos.isEmpty())
    }

    @Test
    fun `recepcion y veterinario no consultan la checklist`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.applyUser(reader())
        advanceUntilIdle()
        viewModel.applyUser(veterinarian(7))
        advanceUntilIdle()

        assertEquals(0, todoApi.todosCalls)
        assertTrue(viewModel.uiState.value.todos.isEmpty())
    }

    @Test
    fun `un fallo de todos deja el dashboard sin checklist`() = runTest(dispatcher) {
        todoApi.todosError = java.io.IOException("sin red")
        val viewModel = viewModel()
        viewModel.applyUser(admin())
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.todos.isEmpty())
        assertEquals(1, todoApi.todosCalls)
    }

    @Test
    fun `cada clave de la checklist mapea a su pantalla de configuracion`() {
        assertEquals(DashboardTodoTarget.SETTINGS, dashboardTodoTarget("clinic_profile"))
        assertEquals(DashboardTodoTarget.SETTINGS, dashboardTodoTarget("catalogs"))
        assertEquals(DashboardTodoTarget.INVOICE_SERIES, dashboardTodoTarget("invoice_series"))
        assertEquals(DashboardTodoTarget.USERS, dashboardTodoTarget("professionals"))
        assertEquals(null, dashboardTodoTarget("desconocido"))
    }
}
