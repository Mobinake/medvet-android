package com.medvet.android.core.attachments

import java.io.InputStream
import java.io.OutputStream

/**
 * Reglas de adjuntos compartidas por la seleccion local y la descarga remota.
 * why: el contrato del servidor acepta imagenes y PDF de hasta 5 MB — #49
 */
const val MAX_ATTACHMENT_BYTES = 5L * 1024 * 1024

const val ATTACHMENT_DIRECTORY = "attachments"

val ALLOWED_ATTACHMENT_MIME_TYPES = setOf(
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/heic",
    "image/heif",
    "application/pdf",
)

val ALLOWED_ATTACHMENT_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "pdf")

class AttachmentTooLargeException(maxBytes: Long) :
    Exception("El adjunto supera los ${maxBytes / (1024 * 1024)} MB permitidos.")

/** Devuelve el mime normalizado cuando el adjunto es una imagen o un PDF; null si no lo es. */
fun attachmentMimeType(mime: String?, fileName: String?): String? {
    val normalized = mime?.trim()?.lowercase()?.substringBefore(';')?.takeIf { it.isNotBlank() }
    if (normalized != null && normalized in ALLOWED_ATTACHMENT_MIME_TYPES) return normalized
    return when (attachmentExtension(fileName)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "pdf" -> "application/pdf"
        else -> null
    }
}

fun attachmentExtension(fileName: String?): String? =
    fileName?.substringAfterLast('.', "")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

fun isImageAttachment(mime: String?): Boolean = mime?.startsWith("image/") == true

fun sanitizeAttachmentName(name: String): String =
    name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "adjunto" }

/** Agrega la extension del mime cuando el nombre elegido no la trae (el servidor valida por extension). */
fun ensureAttachmentExtension(name: String, mime: String?): String {
    if (attachmentExtension(name) != null) return name
    val extension = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "application/pdf" -> "pdf"
        else -> return name
    }
    return "$name.$extension"
}

/**
 * Copia por streaming con tope duro, sin materializar el archivo en memoria.
 * why: leer todo antes de validar el limite de 5 MB puede terminar en OutOfMemoryError — #49
 */
fun copyWithLimit(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long = MAX_ATTACHMENT_BYTES,
): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw AttachmentTooLargeException(maxBytes)
        output.write(buffer, 0, read)
    }
    output.flush()
    return total
}
