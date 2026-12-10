package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.httpError
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppointmentRepositoryTest {
    private val dao = FakeAppointmentDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val repository = AppointmentRepository(dao, pending, scheduler, api)

    private fun draft(localId: String? = null) = AppointmentDraft(
        localId = localId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli(),
        endAt = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli(),
        notes = "Control",
    )

    @Test
    fun `mapear dto a entidad conserva estado sync y horarios`() = runBlocking {
        val entity = FakeMedVetApi.defaultAppointment().toEntity("local-1")

        assertEquals(10, entity.serverId)
        assertEquals("server-3", entity.animalLocalId)
        assertEquals(3, entity.animalServerId)
        assertEquals("Consulta general", entity.consultationTypeName)
        assertEquals(Instant.parse("2026-12-09T09:00:00Z").toEpochMilli(), entity.startAt)
        assertEquals(Instant.parse("2026-12-09T10:00:00Z").toEpochMilli(), entity.endAt)
        assertEquals(AppointmentStatus.PENDING, entity.status)
        assertEquals(SyncStatus.SYNCED, entity.syncStatus)
    }

    @Test
    fun `guardar offline deja pending create con una sola operacion`() = runBlocking {
        api.appointmentCreateError = IOException("sin red")

        val localId = repository.save(draft()).getOrThrow()

        assertEquals(SyncStatus.PENDING_CREATE, dao.rows.getValue(localId).syncStatus)
        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.ENTITY_APPOINTMENT, pending.rows.single().entityType)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `editar dos veces un pending create no duplica la cola`() = runBlocking {
        api.appointmentCreateError = IOException("sin red")
        val localId = repository.save(draft()).getOrThrow()

        repository.save(draft(localId))
        repository.save(draft(localId))

        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
    }

    @Test
    fun `conflicto 409 expone el detail y marca failed conflict`() = runBlocking {
        val detail = "El horario se superpone con otra cita de las 09:00 a las 10:00 (pending)."
        api.appointmentCreateError = httpError(
            409,
            """{"detail":"$detail","code":"CONFLICT_APPOINTMENT_OVERLAP"}""",
        )

        val result = repository.save(draft())

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as? ApiFailure.Conflict
        assertNotNull(failure)
        assertEquals(detail, failure?.detail)
        val localId = dao.rows.keys.single()
        assertEquals(SyncStatus.FAILED_CONFLICT, dao.rows.getValue(localId).syncStatus)
        assertEquals(detail, pending.rows.single().lastError)
    }

    @Test
    fun `guardar online marca synced y vacia la cola`() = runBlocking {
        val localId = repository.save(draft()).getOrThrow()

        assertEquals(SyncStatus.SYNCED, dao.rows.getValue(localId).syncStatus)
        assertEquals(10, dao.rows.getValue(localId).serverId)
        assertTrue(pending.rows.isEmpty())
        assertEquals(1, api.appointmentCreates.size)
    }
}
