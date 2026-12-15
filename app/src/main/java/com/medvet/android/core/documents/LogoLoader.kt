package com.medvet.android.core.documents

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.medvet.android.core.network.ApiEndpoint
import com.medvet.android.core.network.LogoHttpClient
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Descarga el logo de la clinica para el encabezado del PDF; null si no hay o falla. */
interface LogoLoader {
    suspend fun load(url: String?): Bitmap?
}

/**
 * why: el logo es opcional; una descarga lenta o rota nunca debe impedir generar el documento — #17
 *
 * why: el cliente llega calificado ([LogoHttpClient]) porque el de la API reescribe el host contra
 * el backend y manda el token; un logo en un CDN externo fallaba con 404 contra la API — #78
 */
@Singleton
class OkHttpLogoLoader @Inject constructor(
    @Named(LogoHttpClient.QUALIFIER) private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
) : LogoLoader {
    override suspend fun load(url: String?): Bitmap? = withContext(Dispatchers.IO) {
        val target = resolve(url) ?: return@withContext null
        runCatching {
            val request = Request.Builder().url(target).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body.byteStream().use { readBounded(it, MAX_LOGO_BYTES + 1) }
                if (bytes.isEmpty() || bytes.size > MAX_LOGO_BYTES) return@use null
                decodeBounded(bytes)
            }
        }.getOrNull()
    }

    /**
     * why: el tope de [MAX_LOGO_BYTES] es sobre bytes comprimidos; un PNG de 8000x8000 cabe holgado
     * y como ARGB_8888 ocupa ~244 MiB, asi que se leen primero solo las dimensiones y recien
     * despues se decodifica reducido al tamano de dibujo del PDF (`inSampleSize` potencia de 2) — #17
     */
    private fun decodeBounded(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = LogoBounds.sampleSize(bounds.outWidth, bounds.outHeight)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun readBounded(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (total < limit) {
            val read = stream.read(buffer, 0, minOf(buffer.size, limit - total))
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun resolve(url: String?): okhttp3.HttpUrl? {
        val value = url?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.startsWith("http://") || value.startsWith("https://")) {
            return value.toHttpUrlOrNull()
        }
        return endpoint.baseUrl.resolve(value)
    }

    private companion object {
        const val MAX_LOGO_BYTES = 512 * 1024
    }
}

/**
 * Cota de decodificacion del logo: elige el `inSampleSize` (potencia de 2, como exige
 * `BitmapFactory`) que deja el bitmap dentro del ancho de dibujo y del presupuesto de pixeles.
 *
 * why: el logo se dibuja en 96x48 pt, asi que 512 px de ancho sobra para impresion; sin la cota un
 * archivo comprimido chico puede expandir a decenas de MiB en memoria — #17
 */
internal object LogoBounds {
    /** Ancho maximo del bitmap decodificado (dibujo en el PDF: 96 pt). */
    const val MAX_WIDTH = 512

    /** Presupuesto total de pixeles (512x512 = 1 MiB como ARGB_8888). */
    const val MAX_PIXELS = MAX_WIDTH * MAX_WIDTH

    fun sampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (true) {
            val scaledWidth = width / sample
            val scaledHeight = height / sample
            if (scaledWidth <= MAX_WIDTH && scaledWidth.toLong() * scaledHeight <= MAX_PIXELS) {
                return sample
            }
            sample *= 2
        }
    }
}
