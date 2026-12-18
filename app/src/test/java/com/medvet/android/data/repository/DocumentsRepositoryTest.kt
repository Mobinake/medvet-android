package com.medvet.android.data.repository

import com.medvet.android.core.documents.DocumentTooLargeException
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.DocumentsApi
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Contrato del repositorio documental contra un servidor HTTP de prueba (multipart, PATCH,
 * descarga streaming y soft-delete) — #146.
 */
class DocumentsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var api: DocumentsApi
    private lateinit var root: File
    private lateinit var repository: DocumentsRepository

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(DocumentsApi::class.java)
        root = Files.createTempDirectory("documents-repo").toFile()
        repository = DocumentsRepository(api, root, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
        root.deleteRecursively()
    }

    private fun documentJson(id: Int = 5, name: String = "Informe.pdf", expiry: String? = null) =
        """
            {"id":$id,"animal_id":7,"client_id":3,"template_id":null,"name":"$name",
             "mime_type":"application/pdf","file_size":10,"expiry_date":${expiry?.let { "\"$it\"" } ?: "null"},
             "download_url":"/api/v1/documents/$id/download","created_at":"2026-12-18T10:00:00Z",
             "updated_at":"2026-12-18T10:00:00Z"}
        """.trimIndent()

    @Test
    fun `listar documentos manda filtros de alcance y devuelve items`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """{"items":[${documentJson()}],"total":1,"limit":200,"offset":0}"""))

        val result = repository.listDocuments(animalId = 7, clientId = 3)

        val items = result.getOrThrow()
        assertEquals(listOf(5), items.map { it.id })
        val target = server.takeRequest().target
        assertTrue(target, target.startsWith("/api/v1/documents?"))
        assertTrue(target, target.contains("animal_id=7"))
        assertTrue(target, target.contains("client_id=3"))
        assertTrue(target, target.contains("limit=200"))
    }

    @Test
    fun `subir documento arma multipart con campos alcance y archivo`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = documentJson(id = 21, name = "Carnet", expiry = "2027-01-01")))
        val source = File(root, "origen.pdf").apply { writeBytes("%PDF-1.4 contenido".toByteArray()) }

        val result = repository.upload(
            DocumentUploadDraft(
                name = "Carnet",
                file = source,
                mimeType = "application/pdf",
                animalId = 7,
                templateId = 9,
                expiryDate = "2027-01-01",
            ),
        )

        assertEquals(21, result.getOrThrow().id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/documents", request.target)
        assertTrue(request.headers["Idempotency-Key"]?.isNotBlank() == true)
        assertTrue(request.headers["Content-Type"]?.startsWith("multipart/form-data") == true)
        val body = request.body?.utf8().orEmpty()
        assertTrue(body, body.contains("name=\"name\""))
        assertTrue(body, body.contains("Carnet"))
        assertTrue(body, body.contains("name=\"animal_id\""))
        assertTrue(body, body.contains("name=\"template_id\""))
        assertTrue(body, body.contains("name=\"expiry_date\""))
        assertTrue(body, body.contains("filename=\"Carnet.pdf\""))
    }

    @Test
    fun `actualizar documento manda PATCH con nombre vencimiento y plantilla`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = documentJson(id = 5, name = "Nuevo", expiry = "2027-02-02")))

        val result = repository.update(5, "Nuevo", "2027-02-02", templateId = null)

        assertEquals("Nuevo", result.getOrThrow().name)
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/v1/documents/5", request.target)
        assertTrue(request.headers["Idempotency-Key"]?.isNotBlank() == true)
        val body = request.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"name\":\"Nuevo\""))
        assertTrue(body, body.contains("\"expiry_date\":\"2027-02-02\""))
        assertTrue(body, body.contains("\"template_id\":null"))
    }

    @Test
    fun `descargar escribe la cache local con el nombre saneado`() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/pdf")
                .body("%PDF-1.4 bytes")
                .build(),
        )

        val result = repository.download(
            com.medvet.android.testing.documentDto(id = 9, name = "Informe clínico.pdf"),
        )

        val file = result.getOrThrow()
        assertEquals(root, file.parentFile)
        assertTrue(file.name, file.name.startsWith("doc-9-"))
        assertTrue(file.name, file.name.endsWith(".pdf"))
        assertEquals(14L, file.length())
        assertEquals(file, repository.cached(9))
    }

    @Test
    fun `un 404 de descarga se informa como recurso inexistente sin dejar archivo`() = runBlocking {
        server.enqueue(MockResponse(code = 404, body = """{"detail":"El documento no existe."}"""))

        val result = repository.download(
            com.medvet.android.testing.documentDto(id = 10),
        )

        assertTrue(result.exceptionOrNull() is ApiFailure.NotFound)
        assertTrue(root.listFiles().orEmpty().isEmpty())
        assertNull(repository.cached(10))
    }

    @Test
    fun `una descarga mayor a 10 MB se rechaza sin dejar archivo parcial`() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/pdf")
                .body(okio.Buffer().write(ByteArray(10 * 1024 * 1024 + 1)))
                .build(),
        )

        val result = repository.download(
            com.medvet.android.testing.documentDto(id = 11),
        )

        assertTrue(result.exceptionOrNull() is DocumentTooLargeException)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `eliminar documento hace DELETE y devuelve exito`() = runBlocking {
        server.enqueue(MockResponse(code = 204))

        val result = repository.delete(12)

        assertTrue(result.isSuccess)
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/documents/12", request.target)
    }

    @Test
    fun `crear plantilla manda el cuerpo con idempotency key`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 201,
                body = """{"id":3,"name":"Carnet","description":null,"kind":"file_descriptor",
                    "text":null,"required":true,"has_expiry_date":true,
                    "created_at":"2026-12-18T10:00:00Z","updated_at":"2026-12-18T10:00:00Z"}""",
            ),
        )
        val repo = TemplatesRepository(api, Dispatchers.Unconfined)

        val result = repo.create(
            TemplateDraft(
                name = "Carnet",
                kind = TEMPLATE_KIND_FILE_DESCRIPTOR,
                required = true,
                hasExpiryDate = true,
            ),
        )

        assertEquals(3, result.getOrThrow().id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/templates", request.target)
        assertNotNull(request.headers["Idempotency-Key"])
        val body = request.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"kind\":\"file_descriptor\""))
        assertTrue(body, body.contains("\"text\":null"))
        assertTrue(body, body.contains("\"required\":true"))
        assertTrue(body, body.contains("\"has_expiry_date\":true"))
    }
}
