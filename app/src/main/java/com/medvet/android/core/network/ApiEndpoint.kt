package com.medvet.android.core.network

import com.medvet.android.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Singleton
class ApiEndpoint @Inject constructor() {
    @Volatile
    private var override: HttpUrl? = null

    val baseUrl: HttpUrl
        get() = override ?: BuildConfig.MEDVET_BASE_URL.toHttpUrl()

    fun override(url: String): Boolean {
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        override = if (parsed.encodedPath.endsWith("/")) parsed else parsed.newBuilder().addPathSegment("").build()
        return true
    }

    fun reset() {
        override = null
    }
}
