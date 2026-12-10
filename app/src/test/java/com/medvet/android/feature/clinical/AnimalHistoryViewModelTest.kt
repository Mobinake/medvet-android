package com.medvet.android.feature.clinical

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.local.ExamNameRefEntity
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ExamAttachmentRepository
import com.medvet.android.testing.FakeAppointmentDao
import com.medvet.android.testing.FakeClinicalCatalogDao
import com.medvet.android.testing.FakeConsultationDao
import com.medvet.android.testing.FakeExamDao
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.FakePendingOpDao
import com.medvet.android.testing.FakeSyncTrigger
import com.medvet.android.testing.FakeTimelineDao
import com.medvet.android.testing.FakeVaccineDao
import com.medvet.android.testing.httpError
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnimalHistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val catalog = FakeClinicalCatalogDao()
    private val consultations = FakeConsultationDao()
    private val vaccines = FakeVaccineDao()
    private val exams = FakeExamDao()
    private val api = FakeMedVetApi()
    private lateinit var root: File

    private val clinical = ClinicalRepository(
        consultationDao = consultations,
        vaccineDao = vaccines,
        examDao = exams,
        timelineDao = FakeTimelineDao(),
        catalogDao = catalog,
        pendingOpDao = FakePendingOpDao(),
        scheduler = FakeSyncTrigger(),
        appointments = AppointmentRepository(
            FakeAppointmentDao(),
            FakePendingOpDao(),
            FakeSyncTrigger(),
            api,
        ),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        root = Files.createTempDirectory("adjuntos").toFile()
        catalog.examNames["hemograma"] = ExamNameEntity("hemograma", 11, "Hemograma", "100.00", 1)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private fun viewModel() = AnimalHistoryViewModel(
        repository = clinical,
        attachments = ExamAttachmentRepository(api, root, dispatcher),
        savedStateHandle = SavedStateHandle(mapOf("localId" to "animal-1")),
    )

    @Test
    fun `abre el detalle de una consulta con todos los campos`() = runTest(dispatcher) {
        consultations.rows["c1"] = ConsultationEntity(
            localId = "c1",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            consultationTypeId = 2,
            consultationTypeName = "Control",
            title = "Control anual",
            temperature = "38.50",
            indications = "Volver en 30 días",
        )
        val viewModel = viewModel()

        viewModel.openDetail("consultation", "c1")
        advanceUntilIdle()

        val state = viewModel.detail.value as ClinicalDetailUiState.Consultation
        assertEquals("Control", state.row.consultationTypeName)
        assertEquals("38.50", state.row.temperature)
        assertEquals("Volver en 30 días", state.row.indications)
    }

    @Test
    fun `abre el detalle de una vacuna`() = runTest(dispatcher) {
        vaccines.rows["v1"] = VaccineEntity(
            localId = "v1",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            vaccineTypeId = 3,
            vaccineTypeName = "Rabia",
            lot = "L-9",
            booster = "2027-12-09",
        )
        val viewModel = viewModel()

        viewModel.openDetail("vaccine", "v1")
        advanceUntilIdle()

        val state = viewModel.detail.value as ClinicalDetailUiState.Vaccine
        assertEquals("Rabia", state.row.vaccineTypeName)
        assertEquals("L-9", state.row.lot)
    }

    @Test
    fun `el detalle del examen trae los nombres y el adjunto local`() = runTest(dispatcher) {
        val local = File(root, "foto.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        exams.rows["e1"] = ExamEntity(
            localId = "e1",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            attachmentName = "foto.jpg",
            attachmentLocalPath = local.absolutePath,
        )
        exams.refs["e1"] = mutableListOf(ExamNameRefEntity("e1", "hemograma", "100.00"))
        val viewModel = viewModel()

        viewModel.openDetail("exam", "e1")
        advanceUntilIdle()

        val state = viewModel.detail.value as ClinicalDetailUiState.Exam
        assertEquals(listOf("Hemograma"), state.examNames)
        assertEquals(local, state.attachment.file)
        assertTrue(state.attachment.isImage)
    }

    @Test
    fun `el examen remoto se descarga al pedirlo y queda cacheado`() = runTest(dispatcher) {
        api.attachmentBytes = ByteArray(32)
        api.attachmentContentType = "application/pdf"
        exams.rows["e2"] = ExamEntity(
            localId = "e2",
            serverId = 77,
            animalLocalId = "animal-1",
            date = "2026-12-09",
            attachmentName = "informe.pdf",
            attachmentUrl = "/api/v1/exams/77/attachment",
            attachmentUploaded = true,
        )
        val viewModel = viewModel()
        viewModel.openDetail("exam", "e2")
        advanceUntilIdle()
        val before = viewModel.detail.value as ClinicalDetailUiState.Exam
        assertNull(before.attachment.file)
        assertTrue(before.attachment.canDownload)

        viewModel.downloadAttachment()
        advanceUntilIdle()

        val after = viewModel.detail.value as ClinicalDetailUiState.Exam
        assertNotNull(after.attachment.file)
        assertTrue(after.attachment.file!!.exists())
        assertEquals(listOf(77), api.downloadedExamIds)
        assertNull(after.attachment.error)
    }

    @Test
    fun `un 404 al descargar deja el mensaje y no rompe el detalle`() = runTest(dispatcher) {
        api.downloadError = httpError(404, """{"detail":"El examen no tiene adjunto."}""")
        exams.rows["e3"] = ExamEntity(
            localId = "e3",
            serverId = 78,
            animalLocalId = "animal-1",
            date = "2026-12-09",
            attachmentName = "informe.pdf",
            attachmentUrl = "/api/v1/exams/78/attachment",
            attachmentUploaded = true,
        )
        val viewModel = viewModel()
        viewModel.openDetail("exam", "e3")
        advanceUntilIdle()

        viewModel.downloadAttachment()
        advanceUntilIdle()

        val state = viewModel.detail.value as ClinicalDetailUiState.Exam
        assertNull(state.attachment.file)
        assertEquals(ATTACHMENT_MISSING_MESSAGE, state.attachment.error)
        assertEquals(false, state.attachment.downloading)
    }

    @Test
    fun `un adjunto pendiente de subir no se puede descargar`() = runTest(dispatcher) {
        exams.rows["e4"] = ExamEntity(
            localId = "e4",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            attachmentName = "informe.pdf",
            attachmentUploaded = false,
        )
        val viewModel = viewModel()

        viewModel.openDetail("exam", "e4")
        advanceUntilIdle()

        val state = viewModel.detail.value as ClinicalDetailUiState.Exam
        assertTrue(state.attachment.pendingUpload)
        assertEquals(false, state.attachment.canDownload)
        assertNull(state.attachment.file)
    }

    @Test
    fun `cerrar el detalle lo oculta`() = runTest(dispatcher) {
        consultations.rows["c2"] = ConsultationEntity(
            localId = "c2",
            animalLocalId = "animal-1",
            date = "2026-12-09",
            consultationTypeId = 2,
        )
        val viewModel = viewModel()
        viewModel.openDetail("consultation", "c2")
        advanceUntilIdle()

        viewModel.closeDetail()

        assertEquals(ClinicalDetailUiState.Hidden, viewModel.detail.value)
    }

    @Test
    fun `un registro inexistente informa el error`() = runTest(dispatcher) {
        val viewModel = viewModel()

        viewModel.openDetail("exam", "no-existe")
        advanceUntilIdle()

        assertTrue(viewModel.detail.value is ClinicalDetailUiState.Failed)
    }

    @Test
    fun `el error de red se informa con mensaje propio`() {
        assertEquals(
            ATTACHMENT_OFFLINE_MESSAGE,
            attachmentErrorMessage(ApiFailure.Network(java.io.IOException("sin red"))),
        )
        assertEquals(
            ATTACHMENT_MISSING_MESSAGE,
            attachmentErrorMessage(ApiFailure.NotFound("El examen no tiene adjunto.")),
        )
    }
}
