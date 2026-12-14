package com.medvet.android.core.network

import com.medvet.android.di.NetworkModule
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Authenticator
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * El cliente de logos es propio: no reescribe el host hacia el backend, no manda el token de la
 * sesion y acota el tiempo total de la descarga — #78
 */
class LogoHttpClientTest {
    private lateinit var backend: MockWebServer
    private lateinit var cdn: MockWebServer

    @Before
    fun setUp() {
        backend = MockWebServer().apply { start() }
        cdn = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        runCatching { backend.close() }
        runCatching { cdn.close() }
    }

    @Test
    fun `el cliente de logos no lleva los interceptores de la api`() {
        val client = NetworkModule.provideLogoClient()

        assertTrue("interceptores ${client.interceptors}", client.interceptors.isEmpty())
        assertSame(Authenticator.NONE, client.authenticator)
    }

    @Test
    fun `el cliente de logos acota la descarga para no demorar el pdf`() {
        val client = NetworkModule.provideLogoClient()
        val tope = TimeUnit.SECONDS.toMillis(LogoHttpClient.TIMEOUT_SECONDS).toInt()

        assertEquals(tope, client.callTimeoutMillis)
        assertTrue("connect ${client.connectTimeoutMillis}", client.connectTimeoutMillis in 1..tope)
        assertTrue("read ${client.readTimeoutMillis}", client.readTimeoutMillis in 1..tope)
    }

    @Test
    fun `un logo en un host externo se pide a ese host y sin authorization`() {
        cdn.enqueue(MockResponse(code = 200, body = "png"))
        val tokens = SessionTokens().also { it.set("token-de-sesion", "refresh-de-sesion") }
        val client: OkHttpClient = NetworkModule.provideLogoClient()

        // why: la sesion tiene token cargado, asi que un cliente con AuthInterceptor lo filtraria a
        // un tercero; el backend queda arriba solo para detectar una reescritura de host — #78
        assertTrue(tokens.accessToken != null)
        val request = Request.Builder().url(cdn.url("/logo.png")).build()
        val response = client.newCall(request).execute()

        response.use {
            assertEquals(200, it.code)
            assertNull(it.request.header("Authorization"))
        }
        assertEquals(1, cdn.requestCount)
        assertEquals(0, backend.requestCount)
    }
}
