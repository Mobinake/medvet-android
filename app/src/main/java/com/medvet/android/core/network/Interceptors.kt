package com.medvet.android.core.network

import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Interceptor
import okhttp3.Response

@Singleton
class BaseUrlInterceptor @Inject constructor(private val endpoint: ApiEndpoint) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val base = endpoint.baseUrl
        val original = chain.request()
        val rewritten = original.url.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .build()
        return chain.proceed(original.newBuilder().url(rewritten).build())
    }
}

@Singleton
class SessionTokens @Inject constructor() {
    @Volatile
    var accessToken: String? = null

    @Volatile
    var refreshToken: String? = null

    fun set(access: String?, refresh: String?) {
        accessToken = access
        refreshToken = refresh
    }

    fun clear() = set(null, null)
}

@Singleton
class AuthInterceptor @Inject constructor(private val tokens: SessionTokens) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokens.accessToken
        val request = if (token.isNullOrBlank()) {
            chain.request()
        } else {
            chain.request().newBuilder().header("Authorization", "Bearer $token").build()
        }
        return chain.proceed(request)
    }
}
