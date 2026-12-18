package com.medvet.android.feature.dashboard

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.OnboardingTodoRepository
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
import java.util.Locale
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
class DashboardPulseTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeAppointmentDao()
    private val animalDao = FakeAnimalDao()
    private val pending = FakePendingOpDao()
    private val trigger = FakeSyncTrigger()
    private val repository = AppointmentRepository(dao, pending, trigger, FakeMedVetApi())
    private val animals = AnimalRepository(animalDao, pending, trigger, FakeMedVetApi())
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()
    private val clock: Clock =
        Clock.fixed(today.atStartOfDay(zone).plusHours(12).toInstant(), zone)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        connectivity: FakeConnectivityObserver = FakeConnectivityObserver(),
    ) = DashboardViewModel(
        repository,
        animals,
        handle,
        clock,
        connectivity,
        OnboardingTodoRepository(FakeMedVetApi()),
    )

    private fun admin() = UserAccount(
        id = 1,
        username = "admin",
        email = null,
        fullName = "Administrador",
        role = UserRole.ADMIN,
        isActive = true,
    )

    private fun receptionist(permissions: Set<String>) = UserAccount(
        id = 4,
        username = "recepcion",
        email = null,
        fullName = "Recepción",
        role = UserRole.RECEPCION,
        isActive = true,
        permissions = permissions,
    )

    private fun appointment(localId: String, date: LocalDate) = AppointmentEntity(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = date.atStartOfDay(zone).plusHours(9).toInstant().toEpochMilli(),
        endAt = date.atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli(),
        status = AppointmentStatus.PENDING,
        syncStatus = SyncStatus.SYNCED,
    )

    @Test
    fun `navegacion de fecha mueve el dia y vuelve a hoy`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = viewModel(handle)
        viewModel.applyUser(admin())
        advanceUntilIdle()

        viewModel.shiftDate(-1)
        advanceUntilIdle()
        assertEquals(today.minusDays(1), viewModel.uiState.value.date)
        assertEquals(today, viewModel.uiState.value.today)
        assertEquals(today.minusDays(1).toEpochDay(), handle.get<Long>(DashboardViewModel.KEY_DATE))

        viewModel.shiftDate(2)
        advanceUntilIdle()
        assertEquals(today.plusDays(1), viewModel.uiState.value.date)

        viewModel.goToday()
        advanceUntilIdle()
        assertEquals(today, viewModel.uiState.value.date)
    }

    @Test
    fun `rango del dia cubre de medianoche a medianoche`() {
        val date = LocalDate.of(2026, 3, 10)
        val fixedZone = ZoneId.of("America/Argentina/Buenos_Aires")
        val (start, end) = dashboardDayRange(date, fixedZone)

        assertEquals(date.atStartOfDay(fixedZone).toInstant().toEpochMilli(), start)
        assertEquals(date.plusDays(1).atStartOfDay(fixedZone).toInstant().toEpochMilli(), end)
        assertEquals(24 * 60 * 60 * 1000L, end - start)
    }

    @Test
    fun `kpi de estado filtra la agenda y total no filtra`() {
        assertNull(kpiStatusFilter(DashboardUiState.TOTAL_KEY))
        assertEquals(
            AppointmentStatus.CONFIRMED,
            kpiStatusFilter(AppointmentStatus.CONFIRMED),
        )
    }

    @Test
    fun `formato de fecha se localiza en es y pt`() {
        val date = LocalDate.of(2026, 12, 17)
        val spanish = formatDashboardDate(date, date, Locale.forLanguageTag("es"))
        val portuguese = formatDashboardDate(date, date, Locale.forLanguageTag("pt"))

        assertTrue(spanish.startsWith("17 "))
        assertTrue(portuguese.startsWith("17 "))
        assertTrue(spanish != portuguese)

        val previousYear = LocalDate.of(2025, 12, 17)
        assertTrue(formatDashboardDate(previousYear, date, Locale.forLanguageTag("es")).contains("2025"))
    }

    @Test
    fun `usuario sin permiso de citas no ve kpis ni proximas`() = runTest(dispatcher) {
        dao.upsert(appointment("a", today))
        val viewModel = viewModel()
        viewModel.applyUser(receptionist(setOf(Permissions.CLIENT_VIEW, Permissions.CLIENT_ADD)))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.canView)
        assertTrue(state.kpis.isEmpty())
        assertTrue(state.next.isEmpty())
    }

    @Test
    fun `accesos rapidos respetan permisos`() {
        val adminActions = quickActionsFor(admin())
        assertTrue(adminActions.newAppointment)
        assertTrue(adminActions.search)
        assertTrue(adminActions.newClient)

        val readerActions = quickActionsFor(receptionist(setOf(Permissions.APPOINTMENT_VIEW)))
        assertFalse(readerActions.newAppointment)
        assertTrue(readerActions.search)
        assertFalse(readerActions.newClient)

        val noneActions = quickActionsFor(receptionist(emptySet()))
        assertFalse(noneActions.newAppointment)
        assertFalse(noneActions.search)
        assertFalse(noneActions.newClient)
    }

    @Test
    fun `offline depende de conectividad y no de operaciones fallidas`() = runTest(dispatcher) {
        pending.insert(
            PendingSyncOpEntity(
                id = "op-1",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "a",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave-1",
                createdAt = 1L,
                lastError = "network",
            ),
        )
        val connectivity = FakeConnectivityObserver(online = true)
        val viewModel = viewModel(connectivity = connectivity)
        viewModel.applyUser(admin())
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.offline)

        connectivity.online.value = false
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.offline)
    }

    @Test
    fun `pull refresh dispara sync y apaga el indicador`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.applyUser(admin())
        advanceUntilIdle()

        viewModel.pullRefresh()
        advanceUntilIdle()

        assertEquals(1, trigger.syncNowCalls)
        assertFalse(viewModel.refreshing.value)
    }
}
