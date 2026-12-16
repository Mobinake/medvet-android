package com.medvet.android.data.repository

import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.FakeTimelineDao
import com.medvet.android.testing.FakeVaccineDao
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guardar una consulta desde una cita no puede competir con el sync push de la consulta — #111 */
class ClinicalRepositoryConsultationTest {
    private val catalog = FakeClinicalCatalogDao().apply {
        consultationTypes[2] = ConsultationTypeEntity(2, "Control", "150.00")
    }
    private val consultations = FakeConsultationDao()
    private val appointmentDao = FakeAppointmentDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val api = FakeMedVetApi()
    private val appointments = AppointmentRepository(appointmentDao, pending, scheduler, api)
    private val repository = ClinicalRepository(
        consultationDao = consultations,
        vaccineDao = FakeVaccineDao(),
        examDao = FakeExamDao(),
        timelineDao = FakeTimelineDao(),
        catalogDao = catalog,
        pendingOpDao = pending,
        scheduler = scheduler,
        appointments = appointments,
    )

    private fun draft(appointmentLocalId: String? = "cita-1") = ConsultationDraft(
        animalLocalId = "animal-1",
        consultationTypeId = 2,
        date = "2026-12-09",
        appointmentLocalId = appointmentLocalId,
    )

    private fun appointment(serverId: Int?) = AppointmentEntity(
        localId = "cita-1",
        serverId = serverId,
        animalLocalId = "animal-1",
        animalServerId = 5,
        consultationTypeName = "Control",
        startAt = 1_800_000_000_000L,
        endAt = 1_800_000_400_000L,
        status = AppointmentStatus.CONFIRMED,
        syncStatus = if (serverId == null) SyncStatus.PENDING_CREATE else SyncStatus.SYNCED,
    )

    @Test
    fun `atender online no encola la consulta en sync push`() = runBlocking {
        appointmentDao.rows["cita-1"] = appointment(serverId = 10)

        val result = repository.saveConsultation(draft())

        assertTrue(result.isSuccess)
        val row = consultations.rows.values.single()
        assertEquals(SyncStatus.SYNCED, row.syncStatus)
        assertEquals(800, row.serverId)
        assertEquals(1, api.attendCalls)
        assertTrue(pending.rows.isEmpty())
        assertEquals(0, scheduler.requests)
        assertEquals(AppointmentStatus.ATTENDED, appointmentDao.rows.getValue("cita-1").status)
    }

    @Test
    fun `si attend falla por red la consulta queda encolada`() = runBlocking {
        appointmentDao.rows["cita-1"] = appointment(serverId = 10)
        api.attendError = IOException("sin red")

        val result = repository.saveConsultation(draft())

        assertTrue(result.isSuccess)
        val row = consultations.rows.values.single()
        assertEquals(SyncStatus.PENDING_CREATE, row.syncStatus)
        assertEquals("cita-1", row.appointmentLocalId)
        assertEquals(SyncEngine.ENTITY_CONSULTATION, pending.rows.single().entityType)
        assertEquals(false, pending.rows.single().terminal)
        assertEquals(1, scheduler.requests)
        assertEquals(AppointmentStatus.CONFIRMED, appointmentDao.rows.getValue("cita-1").status)
    }

    @Test
    fun `una cita sin server id no llama attend y encola la consulta`() = runBlocking {
        appointmentDao.rows["cita-1"] = appointment(serverId = null)

        val result = repository.saveConsultation(draft())

        assertTrue(result.isSuccess)
        assertEquals(0, api.attendCalls)
        assertEquals(SyncEngine.ENTITY_CONSULTATION, pending.rows.single().entityType)
        assertEquals("cita-1", consultations.rows.values.single().appointmentLocalId)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `una consulta sin cita se encola una sola vez`() = runBlocking {
        val result = repository.saveConsultation(draft(appointmentLocalId = null))

        assertTrue(result.isSuccess)
        assertEquals(0, api.attendCalls)
        assertEquals(SyncEngine.ENTITY_CONSULTATION, pending.rows.single().entityType)
        assertEquals(1, scheduler.requests)
    }
}
