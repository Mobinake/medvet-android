package com.medvet.android.core.documents

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifica que los documentos se compartan por `content://` con permiso de lectura y ACTION_SEND.
 * why: Android 7+ lanza FileUriExposedException con `file://` — #17
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DocumentSharingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /**
     * why: Robolectric crea una Application nueva por test y FileProvider cachea las raices por
     * autoridad en un static; sin limpiarlo el segundo test busca el dataDir del anterior — #17
     */
    @Before
    fun clearFileProviderCache() {
        runCatching {
            val cache = FileProvider::class.java.getDeclaredField("sCache")
            cache.isAccessible = true
            (cache.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    private fun pdfFile(): File {
        val directory = File(app.filesDir, PDF_DIRECTORY).apply { mkdirs() }
        return File(directory, "historia-clinica-toby-2026-12-11.pdf").apply {
            writeText("%PDF-1.4")
        }
    }

    @Test
    fun `la uri del documento es content y usa el FileProvider de la app`() {
        val uri = documentUri(app, pdfFile())

        assertEquals("content", uri.scheme)
        assertTrue(uri.authority.orEmpty().endsWith(".fileprovider"))
    }

    @Test
    fun `el intent de compartir usa ACTION_SEND la uri content y el flag de lectura`() {
        val uri = documentUri(app, pdfFile())

        val intent = shareIntentFor(uri, "application/pdf", subject = "Historia clínica")

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals(uri, intent.getParcelableExtra(Intent.EXTRA_STREAM))
        assertEquals("Historia clínica", intent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `shareDocument abre el chooser con el archivo adjunto`() {
        assertTrue(shareDocument(app, pdfFile(), "application/pdf"))

        val started = requireNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        val inner = requireNotNull(started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, inner.action)
        val stream = requireNotNull(inner.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals("content", stream.scheme)
    }

    @Test
    fun `un archivo fuera de los paths expuestos no se comparte`() {
        val outside = File(app.cacheDir, "fuera.pdf").apply { writeText("x") }

        assertFalse(shareDocument(app, outside, "application/pdf"))
    }
}
