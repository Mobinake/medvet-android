package com.medvet.android.data.repository

import com.medvet.android.core.attachments.AttachmentTooLargeException
import com.medvet.android.core.attachments.copyWithLimit
import com.medvet.android.core.documents.DocumentTooLargeException
import com.medvet.android.core.documents.MAX_DOCUMENT_BYTES
import com.medvet.android.core.documents.documentCacheFileName
import com.medvet.android.core.documents.documentCachePrefix
import com.medvet.android.core.documents.ensureDocumentExtension
import com.medvet.android.core.documents.sanitizeDocumentName
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.DocumentsApi
import com.medvet.android.data.remote.dto.DocumentDto
import com.medvet.android.data.remote.dto.DocumentUpdateDto
import com.medvet.android.di.IoDispatcher
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

data class DocumentUploadDraft(
    val name: String,
    val file: File,
    val mimeType: String,
    val animalId: Int? = null,
    val clientId: Int? = null,
    val templateId: Int? = null,
    val expiryDate: String? = null,
)

/**
 * Repositorio documental online-only (contrato 2.15) — #146.
 * why: los documentos viven en el servidor (sin tabla Room nueva); solo se cachea la descarga en
 * `filesDir/documents` para previsualizar/compartir por FileProvider.
 */
@Singleton
class DocumentsRepository @Inject constructor(
    private val api: DocumentsApi,
    private val root: File,
    @IoDispatcher private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun listDocuments(
        animalId: Int? = null,
        clientId: Int? = null,
        templateId: Int? = null,
        query: String? = null,
    ): Result<List<DocumentDto>> = withContext(dispatcher) {
        runApi {
            api.documents(
                animalId = animalId,
                clientId = clientId,
                templateId = templateId,
                query = query?.trim()?.takeIf { it.isNotBlank() },
                limit = 200,
                offset = 0,
            ).items
        }
    }

    suspend fun upload(draft: DocumentUploadDraft): Result<DocumentDto> = withContext(dispatcher) {
        runApi {
            val mime = draft.mimeType
            val fileName = ensureDocumentExtension(
                sanitizeDocumentName(draft.name),
                mime,
            )
            val fields = buildMap {
                put("name", plainBody(draft.name.trim()))
                draft.animalId?.let { put("animal_id", plainBody(it.toString())) }
                draft.clientId?.let { put("client_id", plainBody(it.toString())) }
                draft.templateId?.let { put("template_id", plainBody(it.toString())) }
                draft.expiryDate?.trim()?.takeIf { it.isNotBlank() }?.let { put("expiry_date", plainBody(it)) }
            }
            val part = MultipartBody.Part.createFormData(
                "file",
                fileName,
                draft.file.asRequestBody(mime.toMediaType()),
            )
            api.uploadDocument(UUID.randomUUID().toString(), fields, part)
        }
    }

    suspend fun update(
        id: Int,
        name: String,
        expiryDate: String?,
        templateId: Int?,
    ): Result<DocumentDto> = withContext(dispatcher) {
        runApi {
            api.updateDocument(
                id = id,
                idempotencyKey = UUID.randomUUID().toString(),
                body = DocumentUpdateDto(
                    name = name.trim(),
                    expiryDate = expiryDate?.trim()?.takeIf { it.isNotBlank() },
                    templateId = templateId,
                ),
            )
        }
    }

    suspend fun delete(id: Int): Result<Unit> = withContext(dispatcher) {
        runApi { api.deleteDocument(id) }
    }

    /** Descarga el archivo a la cache local (tope 10 MB) para abrirlo o compartirlo por FileProvider. */
    suspend fun download(document: DocumentDto): Result<File> = withContext(dispatcher) {
        val directory = root.apply { mkdirs() }
        val target = File(directory, documentCacheFileName(document.id, document.name, document.mimeType))
        val result = runCatching {
            api.downloadDocument(document.id).use { body ->
                if (body.contentLength() > MAX_DOCUMENT_BYTES) {
                    throw DocumentTooLargeException(MAX_DOCUMENT_BYTES)
                }
                FileOutputStream(target).use { output ->
                    try {
                        copyWithLimit(body.byteStream(), output, MAX_DOCUMENT_BYTES)
                    } catch (error: AttachmentTooLargeException) {
                        throw DocumentTooLargeException(MAX_DOCUMENT_BYTES)
                    }
                }
            }
            directory.listFiles()
                ?.filter { it.isFile && it.name.startsWith(documentCachePrefix(document.id)) && it != target }
                ?.forEach { it.delete() }
            target
        }
        result.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                target.delete()
                if (error is DocumentTooLargeException) {
                    Result.failure(error)
                } else {
                    Result.failure(error.toApiFailure())
                }
            },
        )
    }

    fun cached(documentId: Int): File? =
        root.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(documentCachePrefix(documentId)) }

    private fun plainBody(value: String): RequestBody =
        value.toRequestBody("text/plain".toMediaType())

    private inline fun <T> runApi(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Result.failure(error.toApiFailure())
    }
}
