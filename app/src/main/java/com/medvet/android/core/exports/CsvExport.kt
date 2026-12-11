package com.medvet.android.core.exports

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Directorio de los CSV descargados; expuesto por `file_paths.xml`. */
const val EXPORT_DIRECTORY = "exports"

const val CSV_MIME_TYPE = "text/csv"

const val CLIENTS_CSV_FALLBACK = "clientes.csv"

const val PRODUCTS_CSV_FALLBACK = "productos.csv"

/**
 * why: el export se escribe por streaming; un tope evita llenar el almacenamiento si el servidor
 * responde con un archivo inesperadamente grande — #17
 */
const val MAX_EXPORT_BYTES = 25L * 1024 * 1024

/**
 * Nombre del CSV descargado: usa el `filename` del `Content-Disposition` cuando existe y cae al
 * nombre por defecto. Siempre termina en `.csv` y no puede escapar del directorio de exports.
 */
fun csvExportFileName(contentDisposition: String?, fallback: String): String {
    val header = contentDisposition.orEmpty()
    val fromExtended = header.substringAfter("filename*=", "")
        .takeIf { it.isNotBlank() }
        ?.substringAfter("''", "")
        ?.let { decode(it) }
    val fromPlain = header.substringAfter("filename=", "")
        .takeIf { it.isNotBlank() }
        ?.trim()
        ?.trim('"')
    val candidate = fromExtended?.takeIf { it.isNotBlank() }
        ?: fromPlain?.takeIf { it.isNotBlank() }
        ?: fallback
    val cleaned = sanitizeCsvName(candidate)
    return if (cleaned.endsWith(".csv", ignoreCase = true)) cleaned else "$cleaned.csv"
}

/** Quita rutas y caracteres raros; deja un nombre seguro para `filesDir/exports`. */
fun sanitizeCsvName(value: String): String {
    val base = value.substringAfterLast('/').substringAfterLast('\\').trim()
    val safe = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').take(80)
    return safe.ifBlank { "export.csv" }
}

private fun decode(value: String): String? = runCatching {
    URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}.getOrNull()
