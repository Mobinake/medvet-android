package com.medvet.android.core.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentRulesTest {
    @Test
    fun `normaliza alias de mime y acepta solo pdf jpg png`() {
        assertEquals("image/jpeg", documentMimeType("image/jpg", null))
        assertEquals("image/jpeg", documentMimeType("image/pjpeg", "foto.JPG"))
        assertEquals("image/png", documentMimeType("application/octet-stream", "scan.png"))
        assertEquals("application/pdf", documentMimeType(null, "informe.pdf"))
        assertNull(documentMimeType("image/webp", "foto.webp"))
        assertNull(documentMimeType(null, "notas.txt"))
    }

    @Test
    fun `corrige la extension para que coincida con el mime`() {
        assertEquals("informe.pdf", ensureDocumentExtension("informe.pdf", "application/pdf"))
        assertEquals("foto.jpeg", ensureDocumentExtension("foto.jpeg", "image/jpeg"))
        assertEquals("foto.jpg", ensureDocumentExtension("foto.png", "image/jpeg"))
        assertEquals("scan.png", ensureDocumentExtension("scan", "image/png"))
    }

    @Test
    fun `arma el nombre de cache estable por id`() {
        val name = documentCacheFileName(7, "Radiografía tórax.png", "image/png")

        assertEquals("doc-7-Radiograf_a_t_rax.png", name)
        assertEquals("doc-7-", documentCachePrefix(7))
    }
}
