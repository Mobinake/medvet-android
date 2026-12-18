package com.medvet.android.core.exports

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Directorio de los CSV descargados; expuesto por `file_paths.xml`. */
const val EXPORT_DIRECTORY = "exports"

const val CSV_MIME_TYPE = "text/csv"

const val CLIENTS_CSV_FALLBACK = "clientes.csv"

const val PRODUCTS_CSV_FALLBACK = "productos.csv"

/** Nombre por defecto de los CSV de finanzas (`finance-{report}-{year}.csv`, contrato 2.15) — #145. */
fun financeCsvFallback(report: String, year: Int): String =
    sanitizeCsvName("finance-$report-$year.csv")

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
    val parameters = contentDispositionParameters(contentDisposition.orEmpty())
    val fromExtended = parameters
        .firstOrNull { (name, _) -> name == "filename*" }
        ?.second
        ?.let(::decodeExtendedValue)
    val fromPlain = parameters
        .firstOrNull { (name, _) -> name == "filename" }
        ?.second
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

/**
 * Parsea `Content-Disposition` en pares nombre/valor.
 *
 * why: cortar con `substringAfter("filename=")` arrastraba `; size=...` u otros parámetros al
 * nombre del archivo; hay que respetar el `;` separador y las comillas — #80
 */
private fun contentDispositionParameters(header: String): List<Pair<String, String>> =
    DISPOSITION_PARAMETER.findAll(header).map { match ->
        val name = match.groupValues[1].lowercase()
        // why: el valor puede venir entre comillas (admite `;` adentro) o hasta el próximo `;` — #80
        val quoted = match.groups[2]
        val value = if (quoted != null) quoted.value else match.groupValues[3]
        name to value.trim()
    }.toList()

/**
 * Decodifica `filename*=charset'lang'valor-percent-encoded`; si no trae el prefijo RFC 5987 se
 * devuelve tal cual para que el llamador decida.
 */
private fun decodeExtendedValue(value: String): String {
    val parts = value.split('\'', limit = 3)
    val encoded = if (parts.size == 3) parts[2] else value
    return decode(encoded) ?: encoded
}

private fun decode(value: String): String? = runCatching {
    URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}.getOrNull()

private val DISPOSITION_PARAMETER =
    Regex("""([A-Za-z0-9*_-]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;]*))""")
