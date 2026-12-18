package com.medvet.android.core.documents

import com.medvet.android.testing.documentDto
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentExpiryTest {
    private val today = LocalDate.of(2026, 12, 18)

    @Test
    fun `solo lista los documentos que vencen entre hoy y la ventana de 30 dias`() {
        val documents = listOf(
            documentDto(id = 1, expiryDate = today.toString()),
            documentDto(id = 2, expiryDate = today.plusDays(10).toString()),
            documentDto(id = 3, expiryDate = today.plusDays(30).toString()),
            documentDto(id = 4, expiryDate = today.plusDays(31).toString()),
            documentDto(id = 5, expiryDate = today.minusDays(1).toString()),
            documentDto(id = 6, expiryDate = null),
            documentDto(id = 7, expiryDate = "no-es-fecha"),
        )

        val selected = documentsExpiringSoon(documents, today)

        assertEquals(listOf(1, 2, 3), selected.map { it.id })
    }

    @Test
    fun `ordena por fecha de vencimiento mas proxima`() {
        val documents = listOf(
            documentDto(id = 1, expiryDate = today.plusDays(20).toString()),
            documentDto(id = 2, expiryDate = today.plusDays(2).toString()),
        )

        assertEquals(listOf(2, 1), documentsExpiringSoon(documents, today).map { it.id })
    }

    @Test
    fun `calcula los dias restantes y tolera fechas invalidas`() {
        assertEquals(5L, daysUntilDocumentExpiry(today.plusDays(5).toString(), today))
        assertEquals(0L, daysUntilDocumentExpiry(today.toString(), today))
        assertNull(daysUntilDocumentExpiry("", today))
        assertNull(daysUntilDocumentExpiry("2026-13-40", today))
    }
}
