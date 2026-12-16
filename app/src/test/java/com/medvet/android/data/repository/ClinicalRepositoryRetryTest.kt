package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.FakeTimelineDao
import com.medvet.android.testing.FakeVaccineDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** why: un reintento del usuario tiene que reemplazar la operacion terminal del servicio — #48 */
class ClinicalRepositoryRetryTest {
    private val exams = FakeExamDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val repository = ClinicalRepository(
        consultationDao = FakeConsultationDao(),
        vaccineDao = FakeVaccineDao(),
        examDao = exams,
        timelineDao = FakeTimelineDao(),
        catalogDao = FakeClinicalCatalogDao(),
        pendingOpDao = pending,
        scheduler = scheduler,
        appointments = AppointmentRepository(
            FakeAppointmentDao(),
            pending,
            scheduler,
            FakeMedVetApi(),
        ),
    )

    private fun terminalOp(type: String, localId: String) = PendingSyncOpEntity(
        id = "op-$type",
        entityType = type,
        entityLocalId = localId,
        operation = SyncEngine.OP_CREATE,
        idempotencyKey = "clave-$type",
        createdAt = 1L,
        attempts = 1,
        lastError = "Rechazado",
        terminal = true,
    )

    @Test
    fun `retry de un examen en conflicto reencola la creacion`() = runBlocking {
        exams.rows["examen-1"] = ExamEntity(
            localId = "examen-1",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            examType = "collect",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM, "examen-1"))

        repository.retry(SyncEngine.ENTITY_EXAM, "examen-1")

        val op = pending.rows.single()
        assertEquals(SyncEngine.ENTITY_EXAM, op.entityType)
        assertEquals(false, op.terminal)
        assertEquals(SyncStatus.PENDING_CREATE, exams.rows["examen-1"]?.syncStatus)
        assertEquals(null, op.lastError)
        // retry() pide sync y enqueue() tambien; el trabajo es unico, no se duplica en WorkManager
        assertTrue(scheduler.requests >= 1)
    }

    @Test
    fun `retry del examen conserva la operacion del adjunto`() = runBlocking {
        exams.rows["examen-1"] = ExamEntity(
            localId = "examen-1",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            examType = "collect",
            syncStatus = SyncStatus.FAILED_CONFLICT,
        )
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM, "examen-1"))
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM_ATTACHMENT, "examen-1"))

        repository.retry(SyncEngine.ENTITY_EXAM, "examen-1")

        assertEquals(2, pending.rows.size)
        assertTrue(pending.rows.any { it.entityType == SyncEngine.ENTITY_EXAM_ATTACHMENT })
    }

    @Test
    fun `retry de un examen con server id reencola solo el adjunto sin duplicar el examen`() = runBlocking {
        exams.rows["examen-1"] = ExamEntity(
            localId = "examen-1",
            serverId = 10,
            animalLocalId = "animal-1",
            date = "2026-12-09",
            examType = "collect",
            syncStatus = SyncStatus.FAILED_CONFLICT,
            attachmentName = "adjunto.pdf",
            attachmentLocalPath = "/privado/adjunto.pdf",
        )
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM, "examen-1"))
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM_ATTACHMENT, "examen-1"))

        repository.retry(SyncEngine.ENTITY_EXAM, "examen-1")

        val row = exams.rows.getValue("examen-1")
        assertEquals(10, row.serverId)
        assertEquals(SyncStatus.PENDING_UPDATE, row.syncStatus)
        assertTrue(pending.rows.none { it.entityType == SyncEngine.ENTITY_EXAM })
        val attachment = pending.rows.single()
        assertEquals(SyncEngine.ENTITY_EXAM_ATTACHMENT, attachment.entityType)
        assertEquals(SyncEngine.OP_CREATE, attachment.operation)
        assertFalse(attachment.terminal)
        assertNull(attachment.lastError)
        assertTrue(scheduler.requests >= 1)
    }

    @Test
    fun `retry de un examen con server id y sin adjunto pendiente limpia el conflicto`() = runBlocking {
        exams.rows["examen-1"] = ExamEntity(
            localId = "examen-1",
            serverId = 10,
            animalLocalId = "animal-1",
            date = "2026-12-09",
            examType = "collect",
            syncStatus = SyncStatus.FAILED_CONFLICT,
            attachmentUploaded = true,
        )
        pending.insert(terminalOp(SyncEngine.ENTITY_EXAM, "examen-1"))

        repository.retry(SyncEngine.ENTITY_EXAM, "examen-1")

        assertEquals(SyncStatus.SYNCED, exams.rows.getValue("examen-1").syncStatus)
        assertTrue(pending.rows.isEmpty())
    }
}
