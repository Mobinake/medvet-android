package com.medvet.android.feature.documents

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.attachments.AttachmentTooLargeException
import com.medvet.android.core.attachments.copyWithLimit
import com.medvet.android.core.documents.DOCUMENT_UPLOAD_DIRECTORY
import com.medvet.android.core.documents.MAX_DOCUMENT_BYTES
import com.medvet.android.core.documents.documentMimeType
import com.medvet.android.core.documents.ensureDocumentExtension
import com.medvet.android.core.documents.sanitizeDocumentName
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class DocumentPickError { TYPE, SIZE, READ }

class DocumentPickException(val reason: DocumentPickError) : Exception(reason.name)

@StringRes
fun DocumentPickError.messageRes(): Int = when (this) {
    DocumentPickError.TYPE -> R.string.documents_pick_error_type
    DocumentPickError.SIZE -> R.string.documents_pick_error_size
    DocumentPickError.READ -> R.string.documents_pick_error_read
}

data class PickedDocument(
    val file: File,
    val name: String,
    val mimeType: String,
)

/**
 * Copia el archivo elegido (PDF/JPG/PNG <= 10 MB) a cacheDir para subirlo al servidor.
 * why: se usa el selector del sistema sin pedir permisos de almacenamiento y se valida el tope
 * antes de leer todo en memoria — #146
 */
suspend fun copyPickedDocument(context: Context, uri: Uri): Result<PickedDocument> =
    withContext(Dispatchers.IO) { copyPickedDocumentNow(context, uri) }

private fun copyPickedDocumentNow(context: Context, uri: Uri): Result<PickedDocument> {
    val resolver = context.contentResolver
    val displayName = queryColumn(resolver, uri, OpenableColumns.DISPLAY_NAME)
    val mime = documentMimeType(resolver.getType(uri), displayName)
        ?: return Result.failure(DocumentPickException(DocumentPickError.TYPE))
    val name = ensureDocumentExtension(
        displayName?.takeIf { it.isNotBlank() } ?: "documento",
        mime,
    )
    val declaredSize = queryColumn(resolver, uri, OpenableColumns.SIZE)?.toLongOrNull()
    if (declaredSize != null && declaredSize > MAX_DOCUMENT_BYTES) {
        return Result.failure(DocumentPickException(DocumentPickError.SIZE))
    }

    val directory = File(context.cacheDir, DOCUMENT_UPLOAD_DIRECTORY).apply { mkdirs() }
    val target = File(directory, "${UUID.randomUUID()}-${sanitizeDocumentName(name)}")
    val copied = runCatching {
        val input = resolver.openInputStream(uri) ?: throw DocumentPickException(DocumentPickError.READ)
        input.use { source ->
            FileOutputStream(target).use { output ->
                copyWithLimit(source, output, MAX_DOCUMENT_BYTES)
            }
        }
    }
    if (copied.isFailure) {
        target.delete()
        val cause = copied.exceptionOrNull()
        val reason = when (cause) {
            is AttachmentTooLargeException -> DocumentPickError.SIZE
            is DocumentPickException -> cause.reason
            else -> DocumentPickError.READ
        }
        return Result.failure(DocumentPickException(reason))
    }
    return Result.success(PickedDocument(file = target, name = name, mimeType = mime))
}

private fun queryColumn(resolver: ContentResolver, uri: Uri, column: String): String? = runCatching {
    resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
    }
}.getOrNull()
