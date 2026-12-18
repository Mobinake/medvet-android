package com.medvet.android.core.documents

import com.medvet.android.core.attachments.attachmentExtension
import com.medvet.android.core.attachments.sanitizeAttachmentName

/** Reglas de carga del repositorio documental (contrato 2.15) — #146. */
const val MAX_DOCUMENT_BYTES = 10L * 1024 * 1024

/** Directorio bajo filesDir donde se cachean las descargas; expuesto por `file_paths.xml`. */
const val DOCUMENT_DIRECTORY = "documents"

/** Directorio temporal bajo cacheDir para el archivo elegido antes de subirlo. */
const val DOCUMENT_UPLOAD_DIRECTORY = "document-uploads"

val ALLOWED_DOCUMENT_MIME_TYPES = setOf("application/pdf", "image/jpeg", "image/png")

class DocumentTooLargeException(maxBytes: Long) :
    Exception("El documento supera los ${maxBytes / (1024 * 1024)} MB permitidos.")

fun normalizeDocumentMime(value: String?): String =
    when (val clean = value?.trim()?.lowercase()?.substringBefore(';').orEmpty()) {
        "image/jpg", "image/pjpeg" -> "image/jpeg"
        else -> clean
    }

/** Devuelve el MIME normalizado cuando el archivo es PDF/JPG/PNG; null si no está permitido. */
fun documentMimeType(mime: String?, fileName: String?): String? {
    val normalized = normalizeDocumentMime(mime)
    if (normalized in ALLOWED_DOCUMENT_MIME_TYPES) return normalized
    return when (attachmentExtension(fileName)) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        else -> null
    }
}

fun documentExtensionForMime(mime: String): String? = when (normalizeDocumentMime(mime)) {
    "application/pdf" -> "pdf"
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    else -> null
}

/** El servidor valida que la extensión coincida con el MIME; se corrige antes de subir. */
fun ensureDocumentExtension(name: String, mime: String): String {
    val expected = documentExtensionForMime(mime) ?: return name
    val current = attachmentExtension(name)
    val matches = when (expected) {
        "jpg" -> current == "jpg" || current == "jpeg"
        else -> current == expected
    }
    if (matches) return name
    val base = name.substringBeforeLast('.', name).trim().ifBlank { "documento" }
    return "$base.$expected"
}

fun sanitizeDocumentName(name: String): String = sanitizeAttachmentName(name.trim())

/** Nombre estable de la copia local de una descarga; comparte prefijo por id para limpiar viejas. */
fun documentCacheFileName(id: Int, name: String, mimeType: String): String {
    val fileName = sanitizeDocumentName(ensureDocumentExtension(name, mimeType))
    return "doc-$id-$fileName"
}

fun documentCachePrefix(id: Int): String = "doc-$id-"
