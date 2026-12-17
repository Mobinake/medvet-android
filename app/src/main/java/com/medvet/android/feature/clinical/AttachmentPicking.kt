package com.medvet.android.feature.clinical

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.medvet.android.core.attachments.ATTACHMENT_DIRECTORY
import com.medvet.android.core.attachments.AttachmentTooLargeException
import com.medvet.android.core.attachments.MAX_ATTACHMENT_BYTES
import com.medvet.android.core.attachments.attachmentMimeType
import com.medvet.android.core.attachments.copyWithLimit
import com.medvet.android.core.attachments.ensureAttachmentExtension
import com.medvet.android.core.attachments.sanitizeAttachmentName
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val ERROR_ATTACHMENT_TYPE = "El adjunto debe ser una imagen o un PDF."
internal const val ERROR_ATTACHMENT_SIZE = "El adjunto supera los 5 MB permitidos."
internal const val ERROR_ATTACHMENT_READ = "No se pudo leer el archivo elegido."

/**
 * Copia el archivo elegido (imagen o PDF) al almacenamiento privado de la app.
 * why: el contrato limita el adjunto a 5 MB y no se piden permisos de almacenamiento — #49
 */
internal suspend fun copyPickedAttachment(context: Context, uri: Uri): Result<Pair<String, String>> =
    withContext(Dispatchers.IO) { copyPickedAttachmentNow(context, uri) }

private fun copyPickedAttachmentNow(context: Context, uri: Uri): Result<Pair<String, String>> {
    val resolver = context.contentResolver
    val displayName = queryColumn(resolver, uri, OpenableColumns.DISPLAY_NAME)
    val mime = attachmentMimeType(resolver.getType(uri), displayName)
        ?: return Result.failure(IllegalStateException(ERROR_ATTACHMENT_TYPE))
    val name = ensureAttachmentExtension(
        displayName?.takeIf { it.isNotBlank() } ?: "adjunto",
        mime,
    )
    val declaredSize = queryColumn(resolver, uri, OpenableColumns.SIZE)?.toLongOrNull()
    if (declaredSize != null && declaredSize > MAX_ATTACHMENT_BYTES) {
        return Result.failure(IllegalStateException(ERROR_ATTACHMENT_SIZE))
    }

    val directory = File(context.filesDir, ATTACHMENT_DIRECTORY).apply { mkdirs() }
    val target = File(directory, "${UUID.randomUUID()}-${sanitizeAttachmentName(name)}")
    val copied = runCatching {
        val input = resolver.openInputStream(uri) ?: throw IllegalStateException(ERROR_ATTACHMENT_READ)
        input.use { source -> writeWithLimit(source, target) }
    }
    if (copied.isFailure) {
        target.delete()
        val cause = copied.exceptionOrNull()
        val message = when (cause) {
            is AttachmentTooLargeException -> ERROR_ATTACHMENT_SIZE
            else -> cause?.message?.takeIf { it.isNotBlank() } ?: ERROR_ATTACHMENT_READ
        }
        return Result.failure(IllegalStateException(message, cause))
    }
    return Result.success(target.absolutePath to name)
}

private fun writeWithLimit(source: InputStream, target: File) {
    FileOutputStream(target).use { output -> copyWithLimit(source, output) }
}

private fun queryColumn(resolver: ContentResolver, uri: Uri, column: String): String? = runCatching {
    resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
    }
}.getOrNull()
