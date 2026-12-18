package com.medvet.android.feature.documents

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.repository.DocumentsRepository
import com.medvet.android.data.repository.TemplatesRepository
import com.medvet.android.testing.FakeDocumentsApi
import com.medvet.android.testing.documentDto
import com.medvet.android.testing.templateDto
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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
class DocumentsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeDocumentsApi()
    private lateinit var root: File
    private lateinit var repository: DocumentsRepository
    private lateinit var templates: TemplatesRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        root = Files.createTempDirectory("documents-vm").toFile()
        repository = DocumentsRepository(api, root, Dispatchers.Unconfined)
        templates = TemplatesRepository(api, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private fun viewModel() = DocumentsViewModel(
        documents = repository,
        templates = templates,
        clock = clock,
        savedStateHandle = SavedStateHandle(
            mapOf(
                DocumentsViewModel.KEY_ANIMAL_ID to 5,
                DocumentsViewModel.KEY_SUBJECT_NAME to "Firulais",
            ),
        ),
    )

    private fun pickedFile(name: String = "estudio.png"): PickedDocument {
        val file = File(root, "pick-$name").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        return PickedDocument(file = file, name = name, mimeType = "image/png")
    }

    @Test
    fun `carga documentos del animal y marca los proximos a vencer`() = runTest {
        api.documents = listOf(
            documentDto(id = 1, animalId = 5, expiryDate = "2026-12-25"),
            documentDto(id = 2, animalId = 5, expiryDate = "2027-03-01"),
            documentDto(id = 3, animalId = 5, expiryDate = null),
            documentDto(id = 4, animalId = 99, expiryDate = "2026-12-20"),
        )
        api.templates = listOf(
            templateDto(id = 1, kind = "text"),
            templateDto(id = 9, kind = "file_descriptor", name = "Carnet", hasExpiryDate = true),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(3, state.documents.size)
        assertEquals(listOf(1), state.expiringSoon.map { it.id })
        assertEquals(listOf(9), state.templates.map { it.id })
        assertEquals(Triple(5, null, null), api.documentQueries.last())
        assertEquals(5, state.animalId)
        assertEquals("Firulais", state.subjectName)
    }

    @Test
    fun `no sube sin nombre`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onPickedDocument(pickedFile())

        vm.onUploadNameChange("   ")
        vm.confirmUpload()
        advanceUntilIdle()

        assertEquals(R.string.documents_name_required, vm.state.value.errorRes)
        assertTrue(api.uploadFields.isEmpty())
    }

    @Test
    fun `exige vencimiento cuando la plantilla lo pide`() = runTest {
        api.templates = listOf(templateDto(id = 9, kind = "file_descriptor", hasExpiryDate = true))
        val vm = viewModel()
        advanceUntilIdle()
        vm.onPickedDocument(pickedFile())
        vm.onUploadTemplateChange(9)

        vm.confirmUpload()
        advanceUntilIdle()

        assertEquals(R.string.documents_expiry_required, vm.state.value.errorRes)
        assertTrue(api.uploadFields.isEmpty())
    }

    @Test
    fun `sube el documento con alcance del animal y recarga`() = runTest {
        api.templates = listOf(templateDto(id = 9, kind = "file_descriptor", hasExpiryDate = true))
        api.uploadedDocument = documentDto(id = 44, animalId = 5, name = "Carnet", expiryDate = "2026-12-30")
        val vm = viewModel()
        advanceUntilIdle()
        vm.onPickedDocument(pickedFile())
        vm.onUploadNameChange("Carnet")
        vm.onUploadTemplateChange(9)
        vm.onUploadExpiryChange("2026-12-30")

        vm.confirmUpload()
        advanceUntilIdle()

        val fields = api.uploadFields.single()
        assertEquals("Carnet", fields["name"])
        assertEquals("5", fields["animal_id"])
        assertEquals("9", fields["template_id"])
        assertEquals("2026-12-30", fields["expiry_date"])
        assertNotNull(api.uploadParts.single())
        assertNotNull(api.uploadKeys.single())
        assertNull(vm.state.value.uploadDraft)
        assertEquals(R.string.documents_uploaded, vm.state.value.messageRes)
        assertFalse(vm.state.value.uploading)
    }

    @Test
    fun `una fecha invalida no llega al servidor`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onPickedDocument(pickedFile())
        vm.onUploadExpiryChange("31-12-2026")

        vm.confirmUpload()
        advanceUntilIdle()

        assertEquals(R.string.documents_expiry_invalid, vm.state.value.errorRes)
        assertTrue(api.uploadFields.isEmpty())
    }

    @Test
    fun `editar documento manda PATCH con nombre y vencimiento`() = runTest {
        val document = documentDto(id = 7, animalId = 5, name = "Viejo", expiryDate = null)
        api.documents = listOf(document)
        api.updatedDocument = document.copy(name = "Nuevo", expiryDate = "2027-01-15")
        val vm = viewModel()
        advanceUntilIdle()

        vm.beginEdit(document)
        vm.onEditNameChange("Nuevo")
        vm.onEditExpiryChange("2027-01-15")
        vm.confirmEdit()
        advanceUntilIdle()

        val (id, body) = api.documentUpdates.single()
        assertEquals(7, id)
        assertEquals("Nuevo", body.name)
        assertEquals("2027-01-15", body.expiryDate)
        assertNull(body.templateId)
        assertEquals(R.string.documents_updated, vm.state.value.messageRes)
        assertNull(vm.state.value.editDraft)
    }

    @Test
    fun `eliminar hace soft delete en el servidor y recarga`() = runTest {
        val document = documentDto(id = 8, animalId = 5)
        api.documents = listOf(document)
        val vm = viewModel()
        advanceUntilIdle()

        vm.delete(document)
        advanceUntilIdle()

        assertEquals(listOf(8), api.deletedDocumentIds)
        assertEquals(R.string.documents_deleted, vm.state.value.messageRes)
        assertTrue(vm.state.value.documents.isEmpty())
    }

    @Test
    fun `sin red al listar avisa que los documentos requieren internet`() = runTest {
        api.documentsError = IOException("offline")
        api.templatesError = IOException("offline")

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(R.string.documents_error_offline, vm.state.value.errorRes)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `descargar deja el archivo listo para compartir por FileProvider`() = runTest {
        val document = documentDto(id = 12, animalId = 5, name = "Informe.pdf")
        api.documents = listOf(document)
        api.downloadBytes = "%PDF-1.4 contenido".toByteArray()
        val vm = viewModel()
        advanceUntilIdle()

        vm.openFile(document, DocumentFileAction.SHARE)
        advanceUntilIdle()

        val event = vm.state.value.fileEvent
        assertNotNull(event)
        assertEquals(DocumentFileAction.SHARE, event?.action)
        assertEquals("application/pdf", event?.mimeType)
        assertTrue(event?.file?.exists() == true)
        assertTrue(event?.file?.name?.startsWith("doc-12-") == true)
        assertTrue(event?.file?.name?.endsWith(".pdf") == true)

        vm.consumeFileEvent()
        assertNull(vm.state.value.fileEvent)
    }

    @Test
    fun `un 404 al descargar avisa que el archivo no esta disponible`() = runTest {
        val document = documentDto(id = 13, animalId = 5)
        api.documents = listOf(document)
        api.downloadError = com.medvet.android.testing.httpError(404, """{"detail":"no existe"}""")
        val vm = viewModel()
        advanceUntilIdle()

        vm.openFile(document, DocumentFileAction.VIEW)
        advanceUntilIdle()

        assertEquals(R.string.documents_file_unavailable, vm.state.value.errorRes)
        assertNull(vm.state.value.fileEvent)
    }
}
