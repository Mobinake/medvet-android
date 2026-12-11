package com.medvet.android.core.documents

import android.graphics.Bitmap
import com.medvet.android.core.network.ApiEndpoint
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cota de decodificacion del logo: el tope de 512 KiB es sobre el archivo comprimido, asi que el
 * bitmap se decodifica ya reducido al tamano de dibujo del PDF — #17
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogoLoaderTest {
    private lateinit var server: MockWebServer
    private lateinit var loader: OkHttpLogoLoader

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val endpoint = ApiEndpoint().apply { override(server.url("/").toString()) }
        loader = OkHttpLogoLoader(OkHttpClient(), endpoint)
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
    }

    @Test
    fun `un png grande en bytes chicos se decodifica acotado al ancho de dibujo`() = runBlocking {
        val bytes = resource("documents/logo-3000x1500.png")
        // why: 3000x1500 en 9 KiB es exactamente el caso del hallazgo: el tope de bytes no limita
        // la memoria del bitmap (~17 MiB como ARGB_8888) — #17
        assertTrue("fixture ${bytes.size} bytes", bytes.size < 512 * 1024)
        server.enqueue(imageResponse(bytes))

        val logo = requireNotNull(loader.load("/logo.png"))

        assertEquals(375, logo.width)
        assertEquals(187, logo.height)
        assertTrue(logo.width <= LogoBounds.MAX_WIDTH)
    }

    @Test
    fun `un logo chico se decodifica a su tamano original`() = runBlocking {
        server.enqueue(imageResponse(png(200, 100)))

        val logo = requireNotNull(loader.load("/logo.png"))

        assertEquals(200, logo.width)
        assertEquals(100, logo.height)
    }

    @Test
    fun `una respuesta con error no devuelve logo`() = runBlocking {
        server.enqueue(MockResponse(code = 404, body = "nope"))

        assertEquals(null, loader.load("/logo.png"))
    }

    @Test
    fun `el sampleSize queda en potencia de 2 y respeta el presupuesto de pixeles`() {
        assertEquals(16, LogoBounds.sampleSize(8000, 8000))
        assertEquals(8, LogoBounds.sampleSize(3000, 1500))
        assertEquals(1, LogoBounds.sampleSize(96, 48))
        assertEquals(1, LogoBounds.sampleSize(512, 512))
        // why: una imagen sin dimensiones validas no se decodifica, no se escala — #17
        assertEquals(1, LogoBounds.sampleSize(0, 0))

        listOf(1 to 1, 512 to 512, 513 to 1, 8000 to 10, 4000 to 4000, 100000 to 60000).forEach { (w, h) ->
            val sample = LogoBounds.sampleSize(w, h)
            assertTrue("sample $sample no es potencia de 2", Integer.bitCount(sample) == 1)
            val scaledWidth = w / sample
            val scaledHeight = h / sample
            assertTrue("ancho $scaledWidth desde ${w}x$h", scaledWidth <= LogoBounds.MAX_WIDTH)
            assertTrue(
                "pixeles ${scaledWidth * scaledHeight} desde ${w}x$h",
                scaledWidth.toLong() * scaledHeight <= LogoBounds.MAX_PIXELS,
            )
        }
    }

    private fun imageResponse(bytes: ByteArray): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "image/png")
            .body(Buffer().write(bytes))
            .build()

    private fun resource(path: String): ByteArray {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(path)) {
            "fixture no encontrado: $path"
        }
        return stream.use { it.readBytes() }
    }

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = requireNotNull(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
