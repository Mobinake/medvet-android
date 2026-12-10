package com.medvet.android.feature.clinical

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID

internal const val MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024

/**
 * Copia el archivo elegido con el Photo Picker al almacenamiento privado de la app.
 * why: el contrato limita el adjunto a 5 MB y no se piden permisos de galeria — #12
 */
internal fun copyPickedAttachment(context: Context, uri: Uri): Result<Pair<String, String>> {
    val resolver = context.contentResolver
    val displayName = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()?.takeIf { it.isNotBlank() }
    val mime = resolver.getType(uri)
    val extension = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
    val name = displayName ?: "adjunto.${extension ?: "bin"}"
    val bytes = runCatching {
        resolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull() ?: return Result.failure(IllegalStateException("No se pudo leer el archivo elegido."))
    if (bytes.size > MAX_ATTACHMENT_BYTES) {
        return Result.failure(IllegalStateException("El adjunto supera los 5 MB permitidos."))
    }
    val directory = File(context.filesDir, "attachments").apply { mkdirs() }
    val target = File(directory, "${UUID.randomUUID()}-${sanitizeFileName(name)}")
    runCatching { target.writeBytes(bytes) }
        .onFailure { return Result.failure(it) }
    return Result.success(target.absolutePath to name)
}

private fun sanitizeFileName(name: String): String =
    name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "adjunto" }
