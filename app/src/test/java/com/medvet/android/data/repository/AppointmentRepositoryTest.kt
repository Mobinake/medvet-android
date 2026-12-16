package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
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
import org.junit.Assert.assertFalse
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
    fun `conflicto 409 expone el detail y no deja una cita fantasma`() = runBlocking {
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
        // why: la cita rechazada nunca existio en el servidor; no se persiste como conflicto — #48
        assertTrue(dao.rows.isEmpty())
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `guardar online marca synced y vacia la cola`() = runBlocking {
        val localId = repository.save(draft()).getOrThrow()

        assertEquals(SyncStatus.SYNCED, dao.rows.getValue(localId).syncStatus)
        assertEquals(10, dao.rows.getValue(localId).serverId)
        assertTrue(pending.rows.isEmpty())
        assertEquals(1, api.appointmentCreates.size)
    }

    @Test
    fun `retry de una cita fallida sin server id deja pending create y op create`() = runBlocking {
        dao.upsert(stored(serverId = null, syncStatus = SyncStatus.FAILED_CONFLICT))

        repository.retry("cita-1")

        assertEquals(SyncStatus.PENDING_CREATE, dao.rows.getValue("cita-1").syncStatus)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertTrue(api.appointmentUpdates.isEmpty())
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `guardar de nuevo una cita fallida sin server id vuelve a pending create`() = runBlocking {
        dao.upsert(
            stored(
                serverId = null,
                syncStatus = SyncStatus.FAILED_CONFLICT,
                consultationId = 55,
            ),
        )
        api.appointmentCreateError = IOException("sin red")

        repository.save(draft(localId = "cita-1"))

        val saved = dao.rows.getValue("cita-1")
        assertEquals(SyncStatus.PENDING_CREATE, saved.syncStatus)
        assertEquals(55, saved.consultationId)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertTrue(api.appointmentUpdates.isEmpty())
    }

    @Test
    fun `una transicion sin server id conserva la operacion de creacion`() = runBlocking {
        dao.upsert(stored(serverId = null, syncStatus = SyncStatus.PENDING_CREATE))
        pending.insert(
            PendingSyncOpEntity(
                id = "op-create",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "cita-1",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave-create",
                createdAt = 1L,
            ),
        )

        val result = repository.transition("cita-1", AppointmentStatus.CONFIRMED)

        assertTrue(result.isSuccess)
        val stored = dao.rows.getValue("cita-1")
        assertEquals(AppointmentStatus.CONFIRMED, stored.status)
        assertEquals(SyncStatus.PENDING_CREATE, stored.syncStatus)
        assertEquals(1, pending.rows.size)
        assertEquals(SyncEngine.OP_CREATE, pending.rows.single().operation)
        assertTrue(api.appointmentTransitions.isEmpty())
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `una transicion sin red conserva la operacion de transicion`() = runBlocking {
        dao.upsert(stored())
        api.appointmentTransitionError = IOException("sin red")

        val result = repository.transition("cita-1", AppointmentStatus.CONFIRMED)

        assertTrue(result.isSuccess)
        val stored = dao.rows.getValue("cita-1")
        assertEquals(AppointmentStatus.CONFIRMED, stored.status)
        assertEquals(SyncStatus.PENDING_UPDATE, stored.syncStatus)
        assertEquals(SyncEngine.OP_TRANSITION, pending.rows.single().operation)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `borrar una cita creada offline limpia la fila y la cola`() = runBlocking {
        dao.upsert(stored(serverId = null, syncStatus = SyncStatus.PENDING_CREATE))
        pending.insert(
            PendingSyncOpEntity(
                id = "op-create",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "cita-1",
                operation = SyncEngine.OP_CREATE,
                idempotencyKey = "clave-create",
                createdAt = 1L,
            ),
        )

        repository.delete("cita-1")

        assertTrue(dao.rows.isEmpty())
        assertTrue(pending.rows.isEmpty())
        assertEquals(0, api.deleteAppointmentCalls)
    }

    @Test
    fun `borrar una cita sincronizada encola la operacion sin tocar el servidor`() = runBlocking {
        dao.upsert(stored())

        repository.delete("cita-1")

        val row = dao.rows.getValue("cita-1")
        assertEquals(SyncStatus.PENDING_UPDATE, row.syncStatus)
        assertEquals(SyncEngine.OP_DELETE, pending.rows.single().operation)
        assertEquals(0, api.deleteAppointmentCalls)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `un 422 en la creacion devuelve failure y limpia la cita fantasma`() = runBlocking {
        api.appointmentCreateError = httpError(
            422,
            """{"detail":"El horario de la cita no es valido."}""",
        )

        val result = repository.save(draft())

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as? ApiFailure.Validation
        assertEquals("El horario de la cita no es valido.", failure?.detail)
        // why: el servidor rechazo la creacion; la fila nunca existio y no puede quedar fantasma — #111
        assertTrue(dao.rows.isEmpty())
        assertTrue(pending.rows.isEmpty())
        assertEquals(1, api.appointmentCreates.size)
    }

    @Test
    fun `un 403 devuelve failure y deja la operacion terminal sin marcar conflicto`() = runBlocking {
        api.appointmentCreateError = httpError(403, """{"detail":"Permiso insuficiente"}""")

        val result = repository.save(draft())

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as? ApiFailure.Forbidden
        assertEquals("Permiso insuficiente", failure?.detail)
        assertEquals(SyncStatus.PENDING_CREATE, dao.rows.values.single().syncStatus)
        val op = pending.rows.single()
        assertEquals("Permiso insuficiente", op.lastError)
        assertTrue(op.terminal)
    }

    @Test
    fun `retry de una transicion fallida conserva la operacion de transicion`() = runBlocking {
        dao.upsert(
            stored(
                serverId = 10,
                status = AppointmentStatus.CONFIRMED,
                syncStatus = SyncStatus.FAILED_CONFLICT,
            ),
        )
        pending.insert(
            PendingSyncOpEntity(
                id = "op-transition",
                entityType = SyncEngine.ENTITY_APPOINTMENT,
                entityLocalId = "cita-1",
                operation = SyncEngine.OP_TRANSITION,
                idempotencyKey = "clave-transition",
                createdAt = 1L,
                attempts = 1,
                lastError = "Conflicto",
                terminal = true,
            ),
        )

        repository.retry("cita-1")

        val op = pending.rows.single()
        assertEquals(SyncEngine.OP_TRANSITION, op.operation)
        assertEquals("clave-transition", op.idempotencyKey)
        assertFalse(op.terminal)
        assertEquals(null, op.lastError)
        assertEquals(SyncStatus.PENDING_UPDATE, dao.rows.getValue("cita-1").syncStatus)
        assertEquals(AppointmentStatus.CONFIRMED, dao.rows.getValue("cita-1").status)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `un rechazo de transicion deja la operacion terminal y la cita en conflicto`() = runBlocking {
        dao.upsert(stored(serverId = 10, status = AppointmentStatus.CONFIRMED))
        api.appointmentTransitionError = httpError(
            422,
            """{"detail":"La transición no es válida."}""",
        )

        val result = repository.transition("cita-1", AppointmentStatus.ATTENDED)

        assertTrue(result.isFailure)
        val op = pending.rows.single()
        assertEquals(SyncEngine.OP_TRANSITION, op.operation)
        assertTrue(op.terminal)
        assertEquals("La transición no es válida.", op.lastError)
        assertEquals(SyncStatus.FAILED_CONFLICT, dao.rows.getValue("cita-1").syncStatus)
    }

    @Test
    fun `atender usa el endpoint attend y enlaza la consulta en una sola llamada`() = runBlocking {
        dao.upsert(stored(serverId = 10, status = AppointmentStatus.CONFIRMED))
        val body = com.medvet.android.data.remote.dto.ConsultationWriteDto(
            consultationTypeId = 2,
            date = "2026-12-09",
        )

        val result = repository.attend("cita-1", body)

        assertTrue(result.isSuccess)
        assertEquals(1, api.attendCalls)
        assertEquals(AppointmentStatus.ATTENDED, dao.rows.getValue("cita-1").status)
        assertEquals(800, dao.rows.getValue("cita-1").consultationId)
        assertEquals(SyncStatus.SYNCED, dao.rows.getValue("cita-1").syncStatus)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `atender una cita que todavia no existe en el servidor no llama a la api`() = runBlocking {
        dao.upsert(stored(serverId = null, syncStatus = SyncStatus.PENDING_CREATE))

        val result = repository.attend(
            "cita-1",
            com.medvet.android.data.remote.dto.ConsultationWriteDto(
                consultationTypeId = 2,
                date = "2026-12-09",
            ),
        )

        assertTrue(result.isFailure)
        assertEquals(0, api.attendCalls)
    }

    private fun stored(
        localId: String = "cita-1",
        serverId: Int? = 10,
        status: String = AppointmentStatus.PENDING,
        syncStatus: SyncStatus = SyncStatus.SYNCED,
        consultationId: Int? = null,
    ) = AppointmentEntity(
        localId = localId,
        serverId = serverId,
        animalLocalId = "animal-1",
        animalServerId = 3,
        consultationTypeName = "Consulta general",
        startAt = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli(),
        endAt = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli(),
        status = status,
        notes = "Control",
        consultationId = consultationId,
        syncStatus = syncStatus,
    )
}
