package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.datastore.AgendaPreference
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAgendaPreferencesStorage
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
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
class AgendaViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeAppointmentDao()
    private val preferences = FakeAgendaPreferencesStorage()
    private val pendingOps = FakePendingOpDao()
    private val repository = AppointmentRepository(
        dao,
        pendingOps,
        FakeSyncTrigger(),
        FakeMedVetApi(),
    )
    private val monday = LocalDate.of(2026, 12, 7)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()): AgendaViewModel =
        AgendaViewModel(repository, preferences, handle)

    private fun at(date: LocalDate, hour: Long = 9L): Long =
        date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + hour * 3_600_000L

    private fun row(localId: String, date: LocalDate) = AppointmentEntity(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = at(date),
        endAt = at(date, 10L),
        status = AppointmentStatus.PENDING,
        syncStatus = SyncStatus.SYNCED,
    )

    @Test
    fun `vista semana usa rango lunes a domingo`() = runTest(dispatcher) {
        listOf(
            "antes" to monday.minusDays(1),
            "lunes" to monday,
            "miercoles" to monday.plusDays(2),
            "domingo" to monday.plusDays(6),
            "despues" to monday.plusDays(7),
        ).forEach { (id, date) -> dao.upsert(row(id, date)) }

        val viewModel = viewModel()
        viewModel.setView(AgendaView.WEEK)
        viewModel.setDate(monday.plusDays(2))
        advanceUntilIdle()

        val ids = viewModel.uiState.value.items.map { it.localId }.toSet()
        assertEquals(setOf("lunes", "miercoles", "domingo"), ids)
    }

    @Test
    fun `cambiar de semana a dia reduce el rango y actualiza contadores`() = runTest(dispatcher) {
        dao.upsert(row("lunes", monday))
        dao.upsert(row("martes", monday.plusDays(1)))
        val viewModel = viewModel()
        viewModel.setView(AgendaView.WEEK)
        viewModel.setDate(monday)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.items.size)
        assertEquals(2, viewModel.uiState.value.counts[AppointmentStatus.PENDING])

        viewModel.setView(AgendaView.DAY)
        advanceUntilIdle()
        assertEquals(listOf("lunes"), viewModel.uiState.value.items.map { it.localId })
        assertEquals(1, viewModel.uiState.value.counts[AppointmentStatus.PENDING])
    }

    @Test
    fun `vista fecha y filtro quedan en saved state handle`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = viewModel(handle)

        viewModel.setView(AgendaView.WEEK)
        viewModel.setDate(monday)
        viewModel.setStatusFilter(AppointmentStatus.CONFIRMED)
        advanceUntilIdle()

        assertEquals(AgendaView.WEEK.wire, handle.get<String>(AgendaViewModel.KEY_VIEW))
        assertEquals(monday.toEpochDay(), handle.get<Long>(AgendaViewModel.KEY_DATE))
        assertEquals(AppointmentStatus.CONFIRMED, handle.get<String>(AgendaViewModel.KEY_STATUS))
        assertEquals(AppointmentStatus.CONFIRMED, viewModel.uiState.value.statusFilter)
    }

    @Test
    fun `restaura vista y fecha desde datastore`() = runTest(dispatcher) {
        preferences.stored = AgendaPreference(
            view = AgendaView.WEEK.wire,
            dateEpochDay = monday.toEpochDay(),
        )

        val viewModel = viewModel()
        advanceUntilIdle()

        assertEquals(AgendaView.WEEK, viewModel.uiState.value.view)
        assertEquals(monday, viewModel.uiState.value.date)
    }

    @Test
    fun `la lectura de preferencias no pisa la seleccion hecha por el usuario`() = runTest(dispatcher) {
        preferences.stored = AgendaPreference(
            view = AgendaView.WEEK.wire,
            dateEpochDay = monday.toEpochDay(),
        )

        val viewModel = viewModel()
        viewModel.setView(AgendaView.DAY)
        viewModel.setDate(monday.plusDays(1))
        advanceUntilIdle()

        assertEquals(AgendaView.DAY, viewModel.uiState.value.view)
        assertEquals(monday.plusDays(1), viewModel.uiState.value.date)
    }

    @Test
    fun `avanzar en semana salta siete dias`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.setDate(monday)
        viewModel.setView(AgendaView.WEEK)
        advanceUntilIdle()

        viewModel.shift(1)
        advanceUntilIdle()

        assertEquals(monday.plusWeeks(1), viewModel.uiState.value.date)
        assertTrue(viewModel.uiState.value.items.isEmpty())
    }

    @Test
    fun `los errores de sincronizacion por cita llegan al estado`() = runTest(dispatcher) {
        dao.upsert(row("lunes", monday))
        pendingOps.insert(
            PendingSyncOpEntity(
                id = "op-1",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "lunes",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave-1",
                createdAt = 1L,
                attempts = 1,
                lastError = "El animal indicado no existe.",
            ),
        )

        val viewModel = viewModel()
        viewModel.setDate(monday)
        advanceUntilIdle()

        assertEquals(
            "El animal indicado no existe.",
            viewModel.uiState.value.syncErrors["lunes"],
        )
    }
}
