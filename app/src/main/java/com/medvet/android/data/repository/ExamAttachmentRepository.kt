package com.medvet.android.data.repository

import com.medvet.android.core.attachments.MAX_ATTACHMENT_BYTES
import com.medvet.android.core.attachments.attachmentMimeType
import com.medvet.android.core.attachments.copyWithLimit
import com.medvet.android.core.attachments.ensureAttachmentExtension
import com.medvet.android.core.attachments.sanitizeAttachmentName
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Descarga y cachea el adjunto remoto de un examen en `filesDir/attachments`.
 * why: el adjunto vive en el servidor y el detalle clinico debe poder abrirlo sin red la segunda vez — #49
 */
class ExamAttachmentRepository(
    private val api: MedVetApi,
    private val root: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Archivo ya descargado para el examen, si existe en la cache local. */
    fun cached(examServerId: Int): File? =
        root.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(prefix(examServerId)) }

    /**
     * Descarga el adjunto por streaming con tope de 5 MB y lo deja en la cache.
     * Devuelve `ApiFailure.NotFound`/`Unauthorized` para 404/401 y borra el archivo parcial ante cualquier fallo.
     */
    suspend fun download(examServerId: Int, fileName: String?): Result<File> = withContext(dispatcher) {
        val directory = root.apply { mkdirs() }
        val name = ensureAttachmentExtension(fileName?.takeIf { it.isNotBlank() } ?: "adjunto", null)
        val target = File(directory, prefix(examServerId) + sanitizeAttachmentName(name))
        val result = runCatching {
            api.downloadExamAttachment(examServerId).use { body ->
                val contentType = body.contentType()?.toString()
                val resolved = attachmentMimeType(contentType, name)
                    ?: attachmentMimeType(null, name)
                    ?: contentType
                if (resolved == null) throw IllegalStateException("El servidor devolvió un adjunto desconocido.")
                if (body.contentLength() > MAX_ATTACHMENT_BYTES) {
                    throw IllegalStateException("El adjunto supera los 5 MB permitidos.")
                }
                body.byteStream().use { source -> writeLimited(source, target) }
            }
            // why: si cambia el nombre del adjunto no deben quedar dos copias del mismo examen — #49
            directory.listFiles()
                ?.filter { it.isFile && it.name.startsWith(prefix(examServerId)) && it != target }
                ?.forEach { it.delete() }
            target
        }
        result.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                target.delete()
                Result.failure(error.toApiFailure())
            },
        )
    }

    private fun writeLimited(source: InputStream, target: File) {
        FileOutputStream(target).use { output -> copyWithLimit(source, output) }
    }

    private fun prefix(examServerId: Int): String = "exam-$examServerId-"
}
