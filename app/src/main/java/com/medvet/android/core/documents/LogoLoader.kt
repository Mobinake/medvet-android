package com.medvet.android.core.documents

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.medvet.android.core.network.ApiEndpoint
import javax.inject.Inject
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
 */
@Singleton
class OkHttpLogoLoader @Inject constructor(
    private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
) : LogoLoader {
    override suspend fun load(url: String?): Bitmap? = withContext(Dispatchers.IO) {
        val target = resolve(url) ?: return@withContext null
        runCatching {
            val request = Request.Builder().url(target).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body.byteStream().use { it.readNBytes(MAX_LOGO_BYTES + 1) }
                if (bytes.isEmpty() || bytes.size > MAX_LOGO_BYTES) return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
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
