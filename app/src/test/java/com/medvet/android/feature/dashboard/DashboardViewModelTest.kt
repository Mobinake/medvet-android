package com.medvet.android.feature.dashboard

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import java.time.Instant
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
    private val pending = FakePendingOpDao()
    private val repository = AppointmentRepository(dao, pending, FakeSyncTrigger(), FakeMedVetApi())
    private val today = LocalDate.now()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        DashboardViewModel(repository, handle)

    private fun at(date: LocalDate, hour: Long): Long =
        date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + hour * 3_600_000L

    private fun row(localId: String, date: LocalDate, hour: Long, status: String) = AppointmentEntity(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = 3,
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

        viewModel.applyPermissions(canView = true, canAdd = true, canChange = true)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf("total", "pending", "confirmed", "in_consultation", "attended"), state.kpis.map { it.key })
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
        viewModel.applyPermissions(canView = true, canAdd = false, canChange = false)
        advanceUntilIdle()

        assertEquals(listOf("total"), viewModel.uiState.value.kpis.map { it.key })
    }

    @Test
    fun `lista proximas como maximo ocho ordenadas por inicio`() = runTest(dispatcher) {
        val now = Instant.now().toEpochMilli()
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
        val viewModel = viewModel()
        viewModel.applyPermissions(canView = true, canAdd = false, canChange = false)
        advanceUntilIdle()

        val next = viewModel.uiState.value.next
        assertEquals(8, next.size)
        assertEquals("future-1", next.first().localId)
        assertTrue(next.none { it.localId == "attended" })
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
}
