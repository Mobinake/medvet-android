package com.medvet.android.testing

import com.medvet.android.data.remote.DocumentsApi
import com.medvet.android.data.remote.dto.DocumentDto
import com.medvet.android.data.remote.dto.DocumentListDto
import com.medvet.android.data.remote.dto.DocumentUpdateDto
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.remote.dto.TemplateListDto
import com.medvet.android.data.remote.dto.TemplateRenderDto
import com.medvet.android.data.remote.dto.TemplateUpdateDto
import com.medvet.android.data.remote.dto.TemplateWriteDto
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Fakes del modulo documental (#146) en archivo propio para no tocar `Fakes.kt`, que comparten
 * otras ramas en paralelo.
 */
class FakeDocumentsApi : DocumentsApi {
    var templates: List<TemplateDto> = emptyList()
    var documents: List<DocumentDto> = emptyList()
    var createdTemplate: TemplateDto? = null
    var updatedTemplate: TemplateDto? = null
    var rendered: TemplateRenderDto? = null
    var uploadedDocument: DocumentDto? = null
    var updatedDocument: DocumentDto? = null
    var downloadBytes: ByteArray = "%PDF-1.4".toByteArray()
    var downloadContentType: String = "application/pdf"

    var error: Throwable? = null
    var templatesError: Throwable? = null
    var documentsError: Throwable? = null
    var uploadError: Throwable? = null
    var downloadError: Throwable? = null
    var renderError: Throwable? = null
    var deleteError: Throwable? = null

    val templateQueries = mutableListOf<Pair<String?, String?>>()
    val templateWrites = mutableListOf<TemplateWriteDto>()
    val templateUpdates = mutableListOf<Pair<Int, TemplateUpdateDto>>()
    val deletedTemplateIds = mutableListOf<Int>()
    val renderCalls = mutableListOf<Triple<Int, Int?, Int?>>()
    val documentQueries = mutableListOf<Triple<Int?, Int?, Int?>>()
    val uploadFields = mutableListOf<Map<String, String>>()
    val uploadParts = mutableListOf<MultipartBody.Part>()
    val uploadKeys = mutableListOf<String?>()
    val documentUpdates = mutableListOf<Pair<Int, DocumentUpdateDto>>()
    val deletedDocumentIds = mutableListOf<Int>()
    val downloadIds = mutableListOf<Int>()

    private fun fail() {
        error?.let { throw it }
    }

    override suspend fun templates(query: String?, kind: String?, limit: Int, offset: Int): TemplateListDto {
        fail()
        templatesError?.let { throw it }
        templateQueries += query to kind
        val filtered = templates.filter { kind == null || it.kind == kind }
        return TemplateListDto(items = filtered, total = filtered.size, limit = limit, offset = offset)
    }

    override suspend fun createTemplate(idempotencyKey: String?, body: TemplateWriteDto): TemplateDto {
        fail()
        templateWrites += body
        return createdTemplate ?: templateDto(id = 100 + templateWrites.size, name = body.name, kind = body.kind)
    }

    override suspend fun template(id: Int): TemplateDto {
        fail()
        return templates.first { it.id == id }
    }

    override suspend fun updateTemplate(
        id: Int,
        idempotencyKey: String?,
        body: TemplateUpdateDto,
    ): TemplateDto {
        fail()
        templateUpdates += id to body
        return updatedTemplate ?: templateDto(
            id = id,
            name = body.name,
            kind = body.kind,
            text = body.text,
            required = body.required,
            hasExpiryDate = body.hasExpiryDate,
        )
    }

    override suspend fun deleteTemplate(id: Int) {
        fail()
        deleteError?.let { throw it }
        deletedTemplateIds += id
        templates = templates.filterNot { it.id == id }
    }

    override suspend fun renderTemplate(id: Int, animalId: Int?, clientId: Int?): TemplateRenderDto {
        fail()
        renderError?.let { throw it }
        renderCalls += Triple(id, animalId, clientId)
        return rendered ?: TemplateRenderDto(templateId = id, name = "Plantilla", rendered = "ok")
    }

    override suspend fun documents(
        animalId: Int?,
        clientId: Int?,
        templateId: Int?,
        query: String?,
        limit: Int,
        offset: Int,
    ): DocumentListDto {
        fail()
        documentsError?.let { throw it }
        documentQueries += Triple(animalId, clientId, templateId)
        val filtered = documents.filter { doc ->
            (animalId == null || doc.animalId == animalId) &&
                (clientId == null || doc.clientId == clientId) &&
                (templateId == null || doc.templateId == templateId)
        }
        return DocumentListDto(items = filtered, total = filtered.size, limit = limit, offset = offset)
    }

    override suspend fun uploadDocument(
        idempotencyKey: String?,
        fields: Map<String, RequestBody>,
        file: MultipartBody.Part,
    ): DocumentDto {
        fail()
        uploadError?.let { throw it }
        uploadKeys += idempotencyKey
        val values = fields.mapValues { (_, value) -> value.readText() }
        uploadFields += values
        uploadParts += file
        return uploadedDocument ?: documentDto(
            id = 200 + uploadFields.size,
            name = values["name"] ?: "documento",
        )
    }

    override suspend fun document(id: Int): DocumentDto {
        fail()
        return documents.first { it.id == id }
    }

    override suspend fun downloadDocument(id: Int): ResponseBody {
        fail()
        downloadError?.let { throw it }
        downloadIds += id
        return downloadBytes.toResponseBody(downloadContentType.toMediaTypeOrNull())
    }

    override suspend fun updateDocument(
        id: Int,
        idempotencyKey: String?,
        body: DocumentUpdateDto,
    ): DocumentDto {
        fail()
        documentUpdates += id to body
        return updatedDocument ?: documentDto(
            id = id,
            name = body.name,
            expiryDate = body.expiryDate,
            templateId = body.templateId,
        )
    }

    override suspend fun deleteDocument(id: Int) {
        fail()
        deleteError?.let { throw it }
        deletedDocumentIds += id
        documents = documents.filterNot { it.id == id }
    }
}

private fun okhttp3.RequestBody.readText(): String = runCatching {
    val buffer = okio.Buffer()
    writeTo(buffer)
    buffer.readUtf8()
}.getOrDefault("")

fun templateDto(
    id: Int = 1,
    name: String = "Consentimiento",
    description: String? = null,
    kind: String = "text",
    text: String? = "Hola {{client.name}}",
    required: Boolean = false,
    hasExpiryDate: Boolean = false,
) = TemplateDto(
    id = id,
    name = name,
    description = description,
    kind = kind,
    text = if (kind == "text") text else null,
    required = required,
    hasExpiryDate = hasExpiryDate,
)

fun documentDto(
    id: Int = 1,
    animalId: Int? = 5,
    clientId: Int? = 3,
    templateId: Int? = null,
    name: String = "Radiografía.pdf",
    mimeType: String = "application/pdf",
    fileSize: Int = 1024,
    expiryDate: String? = null,
) = DocumentDto(
    id = id,
    animalId = animalId,
    clientId = clientId,
    templateId = templateId,
    name = name,
    mimeType = mimeType,
    fileSize = fileSize,
    expiryDate = expiryDate,
    downloadUrl = "/api/v1/documents/$id/download",
)
