package com.medvet.android.core.attachments

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentFilesTest {
    @Test
    fun `copia por streaming sin materializar el archivo completo`() {
        val payload = ByteArray(32 * 1024) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()

        val copied = copyWithLimit(ByteArrayInputStream(payload), output, MAX_ATTACHMENT_BYTES)

        assertEquals(payload.size.toLong(), copied)
        assertTrue(output.toByteArray().contentEquals(payload))
    }

    @Test
    fun `un archivo mayor al tope aborta la copia`() {
        val payload = ByteArray(2048)
        val output = ByteArrayOutputStream()

        assertThrows(AttachmentTooLargeException::class.java) {
            copyWithLimit(ByteArrayInputStream(payload), output, 1024)
        }
    }

    @Test
    fun `acepta imagenes y pdf por mime`() {
        assertEquals("image/jpeg", attachmentMimeType("image/jpeg", "foto.jpg"))
        assertEquals("application/pdf", attachmentMimeType("application/pdf", "informe.pdf"))
        assertEquals("image/png", attachmentMimeType("IMAGE/PNG; charset=binary", "x.png"))
    }

    @Test
    fun `rechaza documentos que no son imagen ni pdf`() {
        assertNull(attachmentMimeType("text/plain", "notas.txt"))
        assertNull(attachmentMimeType("application/msword", "informe.doc"))
        assertNull(attachmentMimeType(null, "planilla.xlsx"))
        assertNull(attachmentMimeType("application/octet-stream", null))
    }

    @Test
    fun `resuelve el mime por extension cuando el proveedor no lo informa`() {
        assertEquals("application/pdf", attachmentMimeType(null, "escaneo.PDF"))
        assertEquals("image/jpeg", attachmentMimeType(null, "foto.jpeg"))
        assertEquals("image/heic", attachmentMimeType(null, "foto.heic"))
    }

    @Test
    fun `agrega la extension cuando el nombre elegido no la trae`() {
        assertEquals("adjunto.pdf", ensureAttachmentExtension("adjunto", "application/pdf"))
        assertEquals("foto.jpg", ensureAttachmentExtension("foto", "image/jpeg"))
        assertEquals("foto.png", ensureAttachmentExtension("foto.png", "image/jpeg"))
    }

    @Test
    fun `sanea el nombre del adjunto`() {
        assertEquals("informe_final.pdf", sanitizeAttachmentName("informe final.pdf"))
        assertEquals("adjunto", sanitizeAttachmentName(""))
        assertEquals(80, sanitizeAttachmentName("a".repeat(200)).length)
    }

    @Test
    fun `el tope del contrato son 5 MB`() {
        assertEquals(5L * 1024 * 1024, MAX_ATTACHMENT_BYTES)
    }
}
