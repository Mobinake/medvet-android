package com.medvet.android.feature.sync

import com.medvet.android.R
import com.medvet.android.core.network.ConnectivityObserver
import com.medvet.android.core.sync.SyncActivity
import com.medvet.android.core.sync.SyncConflictRetrier
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.testing.FakeConnectivityObserver
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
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

@OptIn(ExperimentalCoroutinesApi::class)
class SyncStatusTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun op(
        id: String,
        entityType: String,
        operation: String,
        lastError: String? = null,
        terminal: Boolean = false,
    ) = PendingSyncOpEntity(
        id = id,
        entityType = entityType,
        entityLocalId = "local-$id",
        operation = operation,
        idempotencyKey = "key-$id",
        createdAt = id.hashCode().toLong(),
        lastError = lastError,
        terminal = terminal,
    )

    @Test
    fun `clasifica pendientes por crear y actualizar separados de conflictos`() {
        val state = buildSyncStatus(
            ops = listOf(
                op("1", SyncEngine.ENTITY_CLIENT, SyncEngine.OP_CREATE),
                op("2", SyncEngine.ENTITY_ANIMAL, SyncEngine.OP_UPDATE),
                op("3", SyncEngine.ENTITY_APPOINTMENT, SyncEngine.OP_DELETE),
                op(
                    "4",
                    SyncEngine.ENTITY_CLIENT,
                    SyncEngine.OP_UPDATE,
                    lastError = "HTTP 409",
                    terminal = true,
                ),
                op(
                    "5",
                    SyncEngine.ENTITY_EXAM_NAME,
                    SyncEngine.OP_CREATE,
                    lastError = "HTTP 422",
                    terminal = true,
                ),
            ),
            offline = false,
            syncing = false,
        )

        assertEquals(1, state.pendingCreate)
        assertEquals(2, state.pendingUpdate)
        assertEquals(3, state.pendingCount)
        assertEquals(2, state.conflictCount)
        assertEquals(listOf("4", "5"), state.conflicts.map { it.id })
        assertEquals(R.string.sync_entity_exam_name, state.conflicts.last().entityLabelRes)
    }

    @Test
    fun `mapea codigos y detalles tecnicos a motivos humanos`() {
        assertEquals(R.string.sync_reason_conflict, syncConflictReasonRes("HTTP 409"))
        assertEquals(R.string.sync_reason_conflict, syncConflictReasonRes("Ya existe un cliente con ese nombre"))
        assertEquals(R.string.sync_reason_forbidden, syncConflictReasonRes("HTTP 403"))
        assertEquals(R.string.sync_reason_not_found, syncConflictReasonRes("HTTP 404"))
        assertEquals(R.string.sync_reason_too_large, syncConflictReasonRes("HTTP 413"))
        assertEquals(R.string.sync_reason_invalid, syncConflictReasonRes("HTTP 422"))
        assertEquals(R.string.sync_reason_invalid, syncConflictReasonRes("Error 400 al validar"))
        assertEquals(R.string.sync_reason_network, syncConflictReasonRes("IOException: network timeout"))
        assertEquals(R.string.sync_reason_unknown, syncConflictReasonRes(null))
        assertEquals(R.string.sync_reason_unknown, syncConflictReasonRes("El servidor rechazo la operacion"))
    }

    @Test
    fun `indicador visible solo con offline, sincronizando o conflictos`() {
        assertFalse(syncIndicatorVisible(offline = false, syncing = false, conflictCount = 0))
        assertFalse(SyncStatusState(pendingCreate = 3, pendingUpdate = 2).indicatorVisible)
        assertTrue(syncIndicatorVisible(offline = true, syncing = false, conflictCount = 0))
        assertTrue(syncIndicatorVisible(offline = false, syncing = true, conflictCount = 0))
        assertTrue(syncIndicatorVisible(offline = false, syncing = false, conflictCount = 1))
    }

    @Test
    fun `navegacion al registro respeta permiso y entidad con ruta`() {
        assertEquals(
            SyncRecordTarget.CLIENT,
            syncRecordTarget(SyncEngine.ENTITY_CLIENT, true, true, true),
        )
        assertNull(syncRecordTarget(SyncEngine.ENTITY_CLIENT, false, true, true))
        assertEquals(
            SyncRecordTarget.ANIMAL,
            syncRecordTarget(SyncEngine.ENTITY_ANIMAL, false, true, false),
        )
        assertEquals(
            SyncRecordTarget.APPOINTMENT,
            syncRecordTarget(SyncEngine.ENTITY_APPOINTMENT, false, false, true),
        )
        assertNull(syncRecordTarget(SyncEngine.ENTITY_EXAM, true, true, true))
    }

    @Test
    fun `viewmodel refleja conectividad real, cola y reintento manual`() = runTest(dispatcher) {
        val dao = FakePendingOpDao()
        val trigger = FakeSyncTrigger()
        val connectivity = FakeConnectivityObserver(online = true)
        val activity = SyncActivity()
        val retrier = FakeConflictRetrier(dao)
        val viewModel = SyncStatusViewModel(dao, retrier, trigger, connectivity, activity)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.indicatorVisible)

        dao.insert(op("1", SyncEngine.ENTITY_CLIENT, SyncEngine.OP_CREATE))
        dao.insert(
            op(
                "2",
                SyncEngine.ENTITY_APPOINTMENT,
                SyncEngine.OP_UPDATE,
                lastError = "HTTP 409",
                terminal = true,
            ),
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.pendingCreate)
        assertEquals(1, state.conflictCount)
        assertTrue(state.indicatorVisible)

        viewModel.retryNow()
        advanceUntilIdle()
        assertEquals(1, trigger.requests)
        assertEquals(1, retrier.calls)
        assertEquals(0, viewModel.uiState.value.conflictCount)
        assertEquals(1, viewModel.uiState.value.pendingUpdate)

        connectivity.online.value = false
        activity.set(true)
        advanceUntilIdle()

        val offlineState = viewModel.uiState.value
        assertTrue(offlineState.offline)
        assertTrue(offlineState.syncing)
    }

    private class FakeConflictRetrier(private val dao: FakePendingOpDao) : SyncConflictRetrier {
        var calls = 0

        override suspend fun resetConflicts() {
            calls += 1
            dao.rows.filter { it.terminal }.forEach { dao.clearTerminal(it.id) }
        }
    }
}
