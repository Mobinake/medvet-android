package com.medvet.android.core.documents

import com.medvet.android.data.remote.dto.DocumentDto
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Ventana de aviso documental: documentos que vencen en los proximos 30 dias. */
const val DOCUMENT_EXPIRY_WINDOW_DAYS = 30L

fun parseDocumentExpiry(value: String?): LocalDate? = try {
    value?.trim()?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
} catch (error: DateTimeParseException) {
    null
}

fun daysUntilDocumentExpiry(expiryDate: String?, today: LocalDate): Long? =
    parseDocumentExpiry(expiryDate)?.let { ChronoUnit.DAYS.between(today, it) }

/** Documentos con `expiry_date` entre hoy y hoy + [days], ordenados por vencimiento proximo. */
fun documentsExpiringSoon(
    documents: List<DocumentDto>,
    today: LocalDate,
    days: Long = DOCUMENT_EXPIRY_WINDOW_DAYS,
): List<DocumentDto> {
    val limit = today.plusDays(days)
    return documents
        .mapNotNull { document ->
            val date = parseDocumentExpiry(document.expiryDate) ?: return@mapNotNull null
            if (date.isBefore(today) || date.isAfter(limit)) null else document to date
        }
        .sortedBy { it.second }
        .map { it.first }
}
