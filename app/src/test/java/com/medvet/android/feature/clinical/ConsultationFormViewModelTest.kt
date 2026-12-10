package com.medvet.android.feature.clinical

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConsultationFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val catalog = FakeClinicalCatalogDao()
    private val consultations = FakeConsultationDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()
    private val appointments = FakeAppointmentDao()
    private val api = FakeMedVetApi()

    private val appointmentRepository = AppointmentRepository(appointments, pending, scheduler, api)
    private val clinical = ClinicalRepository(
        consultationDao = consultations,
        vaccineDao = FakeVaccineDao(),
        examDao = FakeExamDao(),
        timelineDao = FakeTimelineDao(),
        catalogDao = catalog,
        pendingOpDao = pending,
        scheduler = scheduler,
        appointments = appointmentRepository,
    )
    private val clinicalCatalog = ClinicalCatalogRepository(catalog, pending, scheduler)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        catalog.consultationTypes[2] = ConsultationTypeEntity(2, "Control", "150.00")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(appointmentLocalId: String? = null): ConsultationFormViewModel {
        val args = if (appointmentLocalId == null) {
            mapOf<String, Any>("animalLocalId" to "animal-1")
        } else {
            mapOf<String, Any>("animalLocalId" to "animal-1", "appointmentLocalId" to appointmentLocalId)
        }
        return viewModel(SavedStateHandle(args))
    }

    private fun viewModel(handle: SavedStateHandle) = ConsultationFormViewModel(
        repository = clinical,
        catalog = clinicalCatalog,
        savedStateHandle = handle,
    )

    @Test
    fun `guardar arma la consulta con todos los campos clinicos`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update {
            it.copy(
                consultationTypeId = 2,
                date = "2026-12-09",
                title = "Control anual",
                temperature = "38,5",
                bodyweight = "12,3",
                bodyCondition = "3",
                hydration = "Normal",
                mucousMembrane = "Rosadas",
                palpableThyroid = "Sin alteraciones",
                palpableThyroidNote = "Sin nódulos",
                auscultation = "Normal",
                auscultationNote = "Sin soplos",
                abdominalPalpation = "Indolora",
                abdominalPalpationNote = "Sin masas",
                additionalFindings = "Dermatitis leve",
                indications = "Control en 30 días",
            )
        }
        var saved = false

        viewModel.save { saved = true }
        advanceUntilIdle()

        assertTrue(saved)
        val row = consultations.rows.values.single()
        assertEquals("animal-1", row.animalLocalId)
        assertEquals("Control", row.consultationTypeName)
        assertEquals("150.00", row.serviceCost)
        assertEquals("38.50", row.temperature)
        assertEquals("12.30", row.bodyweight)
        assertEquals("3", row.bodyCondition)
        assertEquals("Sin nódulos", row.palpableThyroidNote)
        assertEquals("Sin masas", row.abdominalPalpationNote)
        assertEquals("Dermatitis leve", row.additionalFindings)
        assertEquals(SyncStatus.PENDING_CREATE, row.syncStatus)
        assertEquals(1, pending.rows.size)
        assertEquals("consultation", pending.rows.single().entityType)
        assertEquals(1, scheduler.requests)
    }

    @Test
    fun `la temperatura fuera de rango no guarda y deja el error`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(consultationTypeId = 2, temperature = "50") }

        viewModel.save { }
        advanceUntilIdle()

        assertTrue(consultations.rows.isEmpty())
        assertNotNull(viewModel.uiState.value.error)
    }

    @Test
    fun `el peso fuera de rango no guarda`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(consultationTypeId = 2, bodyweight = "0") }

        viewModel.save { }
        advanceUntilIdle()

        assertTrue(consultations.rows.isEmpty())
        assertNotNull(viewModel.uiState.value.error)
    }

    @Test
    fun `sin tipo de consulta no guarda`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.save { }
        advanceUntilIdle()

        assertTrue(consultations.rows.isEmpty())
        assertEquals("Elegí el tipo de consulta.", viewModel.uiState.value.error)
    }

    @Test
    fun `atender una cita deja la cita atendida y conserva el enlace`() = runTest(dispatcher) {
        appointments.rows["cita-1"] = AppointmentEntity(
            localId = "cita-1",
            serverId = 10,
            animalLocalId = "animal-1",
            animalServerId = 5,
            consultationTypeName = "Control",
            startAt = 1_800_000_000_000L,
            endAt = 1_800_000_400_000L,
            status = AppointmentStatus.CONFIRMED,
            syncStatus = SyncStatus.SYNCED,
        )
        val viewModel = viewModel("cita-1")
        viewModel.update { it.copy(consultationTypeId = 2) }

        viewModel.save { }
        advanceUntilIdle()

        assertEquals("cita-1", consultations.rows.values.single().appointmentLocalId)
        assertEquals(AppointmentStatus.ATTENDED, appointments.rows["cita-1"]?.status)
        assertEquals(SyncStatus.SYNCED, appointments.rows["cita-1"]?.syncStatus)
    }

    @Test
    fun `sin red la cita no se transiciona y la consulta queda encolada`() = runTest(dispatcher) {
        appointments.rows["cita-1"] = AppointmentEntity(
            localId = "cita-1",
            serverId = 10,
            animalLocalId = "animal-1",
            animalServerId = 5,
            consultationTypeName = "Control",
            startAt = 1_800_000_000_000L,
            endAt = 1_800_000_400_000L,
            status = AppointmentStatus.CONFIRMED,
            syncStatus = SyncStatus.SYNCED,
        )
        api.attendError = java.io.IOException("sin red")
        val viewModel = viewModel("cita-1")
        viewModel.update { it.copy(consultationTypeId = 2) }

        viewModel.save { }
        advanceUntilIdle()

        // why: transicionar antes de que exista la consulta devolvia 409
        // APPOINTMENT_REQUIRES_CONSULTATION; ahora el push enlaza — #48
        assertEquals(AppointmentStatus.CONFIRMED, appointments.rows["cita-1"]?.status)
        assertEquals("cita-1", consultations.rows.values.single().appointmentLocalId)
        assertEquals(1, pending.rows.size)
        assertEquals("consultation", pending.rows.single().entityType)
        assertTrue(appointments.rows.containsKey("cita-1"))
    }

    @Test
    fun `el borrador de la consulta se restaura al recrear el formulario`() {
        val handle = SavedStateHandle(
            mapOf(
                "animalLocalId" to "animal-1",
                "draft_consultation_type" to 2,
                "draft_consultation_date" to "2026-12-01",
                "draft_consultation_title" to "Control",
                "draft_consultation_temperature" to "38,5",
                "draft_consultation_weight" to "12,3",
                "draft_consultation_body_condition" to "2",
                "draft_consultation_hydration" to "Normal",
                "draft_consultation_mucous" to "Rosadas",
                "draft_consultation_thyroid" to "Sin alteraciones",
                "draft_consultation_thyroid_note" to "Sin nódulos",
                "draft_consultation_auscultation" to "Normal",
                "draft_consultation_auscultation_note" to "Sin soplos",
                "draft_consultation_abdominal" to "Indolora",
                "draft_consultation_abdominal_note" to "Sin masas",
                "draft_consultation_findings" to "Dermatitis",
                "draft_consultation_indications" to "Control en 30 días",
            ),
        )

        val viewModel = viewModel(handle)

        val state = viewModel.uiState.value
        assertEquals(2, state.consultationTypeId)
        assertEquals("2026-12-01", state.date)
        assertEquals("Control", state.title)
        assertEquals("38,5", state.temperature)
        assertEquals("12,3", state.bodyweight)
        assertEquals("2", state.bodyCondition)
        assertEquals("Normal", state.hydration)
        assertEquals("Rosadas", state.mucousMembrane)
        assertEquals("Sin nódulos", state.palpableThyroidNote)
        assertEquals("Sin soplos", state.auscultationNote)
        assertEquals("Sin masas", state.abdominalPalpationNote)
        assertEquals("Dermatitis", state.additionalFindings)
        assertEquals("Control en 30 días", state.indications)
    }

    @Test
    fun `guardar la consulta limpia el borrador persistido`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf<String, Any>("animalLocalId" to "animal-1"))
        val viewModel = viewModel(handle)
        viewModel.update { it.copy(consultationTypeId = 2, title = "Control") }
        assertTrue(handle.contains("draft_consultation_date"))

        viewModel.save { }
        advanceUntilIdle()

        assertFalse(handle.contains("draft_consultation_date"))
        assertFalse(handle.contains("draft_consultation_title"))
    }
}
