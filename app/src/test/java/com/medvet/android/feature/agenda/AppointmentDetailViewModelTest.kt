package com.medvet.android.feature.agenda

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.network.ApiFailure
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeAppointmentDao()
    private val pendingOps = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val repository = AppointmentRepository(dao, pendingOps, scheduler, api)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(localId: String): AppointmentDetailViewModel {
        val handle = SavedStateHandle()
        handle[AppointmentDetailViewModel.KEY_LOCAL_ID] = localId
        return AppointmentDetailViewModel(repository, handle)
    }

    private fun row(
        localId: String = "cita-1",
        serverId: Int? = 10,
        status: String = AppointmentStatus.PENDING,
        syncStatus: SyncStatus = SyncStatus.SYNCED,
    ) = AppointmentEntity(
        localId = localId,
        serverId = serverId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = 1_800_000_000_000L,
        endAt = 1_800_000_400_000L,
        status = status,
        syncStatus = syncStatus,
    )

    private fun failedOp(
        localId: String = "cita-1",
        operation: String = SyncEngine.OP_UPDATE,
        message: String = "El horario se superpone con otra cita.",
    ) = PendingSyncOpEntity(
        id = "op-$localId",
        entityType = SyncEngine.ENTITY_APPOINTMENT,
        entityLocalId = localId,
        operation = operation,
        idempotencyKey = "clave-$localId",
        createdAt = 1L,
        attempts = 1,
        lastError = message,
    )

    @Test
    fun `el detalle carga la cita por localId y expone el error de sincronizacion`() =
        runTest(dispatcher) {
            dao.upsert(row(syncStatus = SyncStatus.FAILED_CONFLICT))
            pendingOps.insert(failedOp())

            val viewModel = viewModel("cita-1")
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("cita-1", state.appointment?.localId)
            assertEquals("El horario se superpone con otra cita.", state.syncError)
        }

    @Test
    fun `el error de sincronizacion de otra cita no se muestra`() = runTest(dispatcher) {
        dao.upsert(row())
        dao.upsert(row(localId = "cita-2"))
        pendingOps.insert(failedOp(localId = "cita-2", message = "Error de la otra cita"))

        val viewModel = viewModel("cita-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("cita-1", state.appointment?.localId)
        assertNull(state.syncError)
    }

    @Test
    fun `retry devuelve la cita fallida a pendiente y pide sincronizar`() = runTest(dispatcher) {
        dao.upsert(row(syncStatus = SyncStatus.FAILED_CONFLICT))
        pendingOps.insert(failedOp())

        val viewModel = viewModel("cita-1")
        advanceUntilIdle()

        viewModel.retry()
        advanceUntilIdle()

        assertEquals(SyncStatus.PENDING_UPDATE, dao.rows.getValue("cita-1").syncStatus)
        assertEquals(SyncEngine.OP_UPDATE, pendingOps.rows.single().operation)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `una transicion rechazada por conflicto expone el error y marca conflicto`() =
        runTest(dispatcher) {
            val detail = "La cita ya fue confirmada por otro usuario."
            dao.upsert(row())
            api.appointmentTransitionError = httpError(409, """{"detail":"$detail"}""")

            val viewModel = viewModel("cita-1")
            advanceUntilIdle()

            viewModel.transition(AppointmentStatus.CONFIRMED)
            advanceUntilIdle()

            val failure = viewModel.error.value as? ApiFailure.Conflict
            assertEquals(detail, failure?.detail)
            assertEquals(SyncStatus.FAILED_CONFLICT, dao.rows.getValue("cita-1").syncStatus)

            viewModel.dismissError()
            assertNull(viewModel.error.value)
        }

    @Test
    fun `una transicion sin server id no llama al servidor y conserva la creacion`() =
        runTest(dispatcher) {
            dao.upsert(row(serverId = null, syncStatus = SyncStatus.PENDING_CREATE))
            pendingOps.insert(failedOp(operation = SyncEngine.OP_CREATE, message = "Sin red"))

            val viewModel = viewModel("cita-1")
            advanceUntilIdle()

            viewModel.transition(AppointmentStatus.CONFIRMED)
            advanceUntilIdle()

            val stored = dao.rows.getValue("cita-1")
            assertEquals(AppointmentStatus.CONFIRMED, stored.status)
            assertEquals(SyncStatus.PENDING_CREATE, stored.syncStatus)
            assertEquals(SyncEngine.OP_CREATE, pendingOps.rows.single().operation)
            assertTrue(api.appointmentTransitions.isEmpty())
            assertTrue(scheduler.requests >= 1)
        }
}
