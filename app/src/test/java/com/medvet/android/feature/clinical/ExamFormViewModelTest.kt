package com.medvet.android.feature.clinical

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.sync.SyncEngine
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.EXAM_TYPE_REQUEST
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.FakeTimelineDao
import com.medvet.android.testing.FakeVaccineDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
class ExamFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val catalog = FakeClinicalCatalogDao()
    private val exams = FakeExamDao()
    private val pending = FakePendingOpDao()
    private val scheduler = FakeSyncTrigger()

    private val clinical = ClinicalRepository(
        consultationDao = FakeConsultationDao(),
        vaccineDao = FakeVaccineDao(),
        examDao = exams,
        timelineDao = FakeTimelineDao(),
        catalogDao = catalog,
        pendingOpDao = pending,
        scheduler = scheduler,
        appointments = AppointmentRepository(
            FakeAppointmentDao(),
            pending,
            scheduler,
            FakeMedVetApi(),
        ),
    )
    private val clinicalCatalog = ClinicalCatalogRepository(catalog, pending, scheduler)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        catalog.examCategories[1] = ExamCategoryEntity(1, "Laboratorio")
        catalog.examNames["hemograma"] = ExamNameEntity("hemograma", 11, "Hemograma", "100.00", 1)
        catalog.examNames["bioquimica"] = ExamNameEntity("bioquimica", 12, "Bioquímica", "50.00", 1)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handle: SavedStateHandle = SavedStateHandle(mapOf("animalLocalId" to "animal-1")),
    ) = ExamFormViewModel(
        repository = clinical,
        catalog = clinicalCatalog,
        savedStateHandle = handle,
    )

    @Test
    fun `un examen de toma suma el precio de sus nombres`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.toggleName("hemograma")
        viewModel.toggleName("bioquimica")

        viewModel.save { }
        advanceUntilIdle()

        val row = exams.rows.values.single()
        assertEquals("150.00", row.serviceCost)
        assertEquals(SyncStatus.PENDING_CREATE, row.syncStatus)
        assertEquals(setOf("hemograma", "bioquimica"), exams.nameLocalIds(row.localId).toSet())
        assertEquals(1, pending.rows.size)
        assertEquals("exam", pending.rows.single().entityType)
    }

    @Test
    fun `un pedido de examen no cobra`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(examType = EXAM_TYPE_REQUEST) }
        viewModel.toggleName("hemograma")

        viewModel.save { }
        advanceUntilIdle()

        val row = exams.rows.values.single()
        assertEquals("0.00", row.serviceCost)
        assertTrue(row.paid)
    }

    @Test
    fun `sin examenes elegidos no guarda`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.save { }
        advanceUntilIdle()

        assertTrue(exams.rows.isEmpty())
        assertEquals("Elegí al menos un examen.", viewModel.uiState.value.error)
    }

    @Test
    fun `la creacion rapida agrega el nombre y lo encola para subir`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografía", quickPrice = "200", quickCategoryId = 1) }

        viewModel.quickCreate()
        advanceUntilIdle()

        val created = catalog.examNames.values.firstOrNull { it.name == "Radiografía" }
        assertNotNull(created)
        assertNull(created?.serverId)
        assertTrue(viewModel.uiState.value.selectedIds.contains(created?.localId))
        assertEquals("exam_name", pending.rows.single().entityType)

        viewModel.save { }
        advanceUntilIdle()
        assertEquals("200.00", exams.rows.values.single().serviceCost)
    }

    @Test
    fun `un adjunto elegido se guarda y se encola despues del examen`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.toggleName("hemograma")
        viewModel.onAttachmentPicked("/privado/attachments/foto.jpg", "foto.jpg")

        viewModel.save { }
        advanceUntilIdle()

        val row = exams.rows.values.single()
        assertEquals("/privado/attachments/foto.jpg", row.attachmentLocalPath)
        assertEquals("foto.jpg", row.attachmentName)
        assertTrue(pending.rows.map { it.entityType }.contains("exam_attachment"))
    }

    @Test
    fun `un adjunto rechazado deja el mensaje y no rompe el formulario`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.onAttachmentError("El adjunto supera los 5 MB permitidos.")

        assertEquals("El adjunto supera los 5 MB permitidos.", viewModel.uiState.value.error)
        assertNull(viewModel.uiState.value.attachmentPath)
    }

    @Test
    fun `un precio no numerico en la creacion rapida no crea el examen`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografía", quickPrice = "abc", quickCategoryId = 1) }

        viewModel.quickCreate()
        advanceUntilIdle()

        assertTrue(catalog.examNames.values.none { it.name == "Radiografía" })
        assertTrue(pending.rows.isEmpty())
        assertTrue(viewModel.uiState.value.error.orEmpty().contains("precio"))
        assertTrue(viewModel.uiState.value.selectedIds.isEmpty())
    }

    @Test
    fun `un precio con mas de dos decimales se redondea y el cobro no rompe`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografía", quickPrice = "100,125", quickCategoryId = 1) }

        viewModel.quickCreate()
        advanceUntilIdle()

        val created = catalog.examNames.values.single { it.name == "Radiografía" }
        assertEquals("100.13", created.price)

        viewModel.save { }
        advanceUntilIdle()

        assertEquals("100.13", exams.rows.values.single().serviceCost)
    }

    @Test
    fun `el borrador del examen se restaura al recrear el formulario`() {
        val handle = SavedStateHandle(
            mapOf(
                "animalLocalId" to "animal-1",
                "draft_exam_date" to "2026-12-01",
                "draft_exam_type" to "request",
                "draft_exam_selected" to arrayListOf("hemograma"),
                "draft_exam_note" to "nota guardada",
                "draft_exam_attachment_path" to "/privado/attachments/foto.jpg",
                "draft_exam_attachment_name" to "foto.jpg",
                "draft_exam_quick_name" to "Perfil",
                "draft_exam_quick_price" to "10",
                "draft_exam_quick_category" to 1,
            ),
        )

        val viewModel = viewModel(handle)

        val state = viewModel.uiState.value
        assertEquals("animal-1", state.animalLocalId)
        assertEquals("2026-12-01", state.date)
        assertEquals("request", state.examType)
        assertEquals(setOf("hemograma"), state.selectedIds)
        assertEquals("nota guardada", state.note)
        assertEquals("/privado/attachments/foto.jpg", state.attachmentPath)
        assertEquals("foto.jpg", state.attachmentName)
        assertEquals("Perfil", state.quickName)
        assertEquals("10", state.quickPrice)
        assertEquals(1, state.quickCategoryId)
    }

    @Test
    fun `guardar el examen limpia el borrador persistido`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf("animalLocalId" to "animal-1"))
        val viewModel = viewModel(handle)
        viewModel.toggleName("hemograma")
        assertEquals(true, handle.contains("draft_exam_date"))

        viewModel.save { }
        advanceUntilIdle()

        assertFalse(handle.contains("draft_exam_date"))
        assertFalse(handle.contains("draft_exam_selected"))
    }

    @Test
    fun `un nombre de examen rechazado se puede reintentar`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografía", quickPrice = "200", quickCategoryId = 1) }
        viewModel.quickCreate()
        advanceUntilIdle()
        val created = catalog.examNames.values.single { it.name == "Radiografía" }
        pending.markTerminal(pending.rows.single().id, "Permiso insuficiente")

        viewModel.retryExamName(created.localId)
        advanceUntilIdle()

        val retried = pending.rows.single()
        assertEquals(SyncEngine.ENTITY_EXAM_NAME, retried.entityType)
        assertEquals(created.localId, retried.entityLocalId)
        assertFalse(retried.terminal)
        assertNull(retried.lastError)
    }

    @Test
    fun `un nombre de examen rechazado se puede corregir y reenviar`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografia", quickPrice = "200", quickCategoryId = 1) }
        viewModel.quickCreate()
        advanceUntilIdle()
        val created = catalog.examNames.values.single { it.name == "Radiografia" }
        pending.markTerminal(pending.rows.single().id, "El nombre ya existe")

        viewModel.editExamName(created)
        assertEquals(created.localId, viewModel.uiState.value.editingNameId)
        viewModel.update { it.copy(quickName = "Radiografía de tórax") }
        viewModel.quickCreate()
        advanceUntilIdle()

        assertEquals("Radiografía de tórax", catalog.examNames.getValue(created.localId).name)
        val op = pending.rows.single()
        assertEquals(SyncEngine.ENTITY_EXAM_NAME, op.entityType)
        assertFalse(op.terminal)
        assertNull(op.lastError)
        assertNull(viewModel.uiState.value.editingNameId)
        assertEquals(1, catalog.examNames.values.count { it.name.contains("Radiografía") })
    }

    @Test
    fun `los nombres rechazados exponen su error en el catalogo`() = runTest(dispatcher) {
        val viewModel = viewModel()
        viewModel.update { it.copy(quickName = "Radiografía", quickPrice = "200", quickCategoryId = 1) }
        viewModel.quickCreate()
        advanceUntilIdle()
        val created = catalog.examNames.values.single { it.name == "Radiografía" }
        pending.markTerminal(pending.rows.single().id, "Permiso insuficiente")

        val state = viewModel.catalogState.first { it.nameErrors.isNotEmpty() }

        assertEquals("Permiso insuficiente", state.nameErrors[created.localId])
    }
}
