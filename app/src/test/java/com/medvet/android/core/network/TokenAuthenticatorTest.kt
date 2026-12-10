package com.medvet.android.core.network

import com.medvet.android.core.session.SessionBus
import com.medvet.android.core.session.SessionCleaner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TokenAuthenticatorTest {
    private fun unauthorized(token: String): Response {
        val request = Request.Builder()
            .url("https://medvet.local/api/v1/users")
            .header("Authorization", "Bearer $token")
            .build()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .build()
    }

    @Test
    fun `renueva el token y reintenta con el nuevo`() {
        val tokens = SessionTokens().apply { set("viejo", "refresh-1") }
        val refresher = object : TokenRefresher {
            override fun refreshSync(refreshToken: String): Boolean {
                tokens.set("nuevo", "refresh-2")
                return true
            }
        }
        val authenticator = TokenAuthenticator(tokens, refresher, FakeCleaner(), SessionBus())

        val retried = authenticator.authenticate(null, unauthorized("viejo"))

        assertNotNull(retried)
        assertEquals("Bearer nuevo", retried?.header("Authorization"))
    }

    @Test
    fun `sin refresh token no reintenta y limpia la sesion`() {
        val tokens = SessionTokens().apply { set("viejo", null) }
        val cleaner = FakeCleaner()
        val bus = SessionBus()
        val authenticator = TokenAuthenticator(
            tokens,
            object : TokenRefresher {
                override fun refreshSync(refreshToken: String): Boolean = false
            },
            cleaner,
            bus,
        )

        assertEquals(null, authenticator.authenticate(null, unauthorized("viejo")))
        assertEquals(null, tokens.accessToken)
        assertEquals(true, cleaner.cleared)
        assertEquals(1, bus.revoked.value)
    }

    @Test
    fun `dos 401 concurrentes disparan un solo refresh`() {
        val tokens = SessionTokens().apply { set("viejo", "refresh-1") }
        val calls = AtomicInteger(0)
        val refresher = object : TokenRefresher {
            override fun refreshSync(refreshToken: String): Boolean {
                calls.incrementAndGet()
                Thread.sleep(100)
                tokens.set("nuevo", "refresh-2")
                return true
            }
        }
        val authenticator = TokenAuthenticator(tokens, refresher, FakeCleaner(), SessionBus())
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val results = List(2) {
            pool.submit<Request?> {
                start.await()
                authenticator.authenticate(null, unauthorized("viejo"))
            }
        }
        start.countDown()

        val retried = results.map { it.get(5, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals(1, calls.get())
        assertEquals(listOf("Bearer nuevo", "Bearer nuevo"), retried.map { it?.header("Authorization") })
    }
}

private class FakeCleaner : SessionCleaner {
    var cleared = false

    override suspend fun clearStored() {
        cleared = true
    }
}
