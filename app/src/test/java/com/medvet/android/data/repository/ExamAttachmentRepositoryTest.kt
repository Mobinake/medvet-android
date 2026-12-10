package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.testing.FakeMedVetApi
import com.medvet.android.testing.httpError
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExamAttachmentRepositoryTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeMedVetApi()
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("adjuntos").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun repository() = ExamAttachmentRepository(api, root, dispatcher)

    @Test
    fun `descarga el adjunto en la cache de filesDir`() = runTest(dispatcher) {
        api.attachmentBytes = ByteArray(64) { it.toByte() }
        api.attachmentContentType = "application/pdf"

        val result = repository().download(77, "informe.pdf")

        val file = result.getOrThrow()
        assertEquals(root, file.parentFile)
        assertTrue(file.name.startsWith("exam-77-"))
        assertTrue(file.name.endsWith("informe.pdf"))
        assertEquals(64L, file.length())
        assertEquals(file, repository().cached(77))
    }

    @Test
    fun `un 404 se informa como recurso inexistente y no deja archivos`() = runTest(dispatcher) {
        api.downloadError = httpError(404, """{"detail":"El examen no tiene adjunto."}""")

        val result = repository().download(88, "informe.pdf")

        assertTrue(result.exceptionOrNull() is ApiFailure.NotFound)
        assertTrue(root.listFiles().orEmpty().isEmpty())
        assertNull(repository().cached(88))
    }

    @Test
    fun `un 401 se informa como sesion vencida`() = runTest(dispatcher) {
        api.downloadError = httpError(401)

        val result = repository().download(89, "informe.pdf")

        assertTrue(result.exceptionOrNull() is ApiFailure.Unauthorized)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `un adjunto mayor a 5 MB se rechaza sin dejar el archivo parcial`() = runTest(dispatcher) {
        api.attachmentBytes = ByteArray(5 * 1024 * 1024 + 1)
        api.attachmentContentType = "application/pdf"

        val result = repository().download(90, "informe.pdf")

        assertNotNull(result.exceptionOrNull())
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("exam-90-") })
    }

    @Test
    fun `un adjunto nuevo reemplaza la copia anterior del mismo examen`() = runTest(dispatcher) {
        api.attachmentBytes = ByteArray(8)
        assertTrue(repository().download(91, "primero.pdf").isSuccess)

        api.attachmentBytes = ByteArray(16)
        val second = repository().download(91, "segundo.pdf").getOrThrow()

        val files = root.listFiles().orEmpty().filter { it.name.startsWith("exam-91-") }
        assertEquals(1, files.size)
        assertEquals(second, files.single())
        assertTrue(files.single().name.endsWith("segundo.pdf"))
    }
}
