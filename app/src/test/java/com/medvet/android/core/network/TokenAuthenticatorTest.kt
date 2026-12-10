package com.medvet.android.core.network

import com.medvet.android.core.session.SessionBus
import com.medvet.android.core.session.SessionCleaner
import com.medvet.android.core.sync.SessionDataWiper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            override fun refreshSync(refreshToken: String): RefreshOutcome {
                tokens.set("nuevo", "refresh-2")
                return RefreshOutcome.REFRESHED
            }
        }
        val authenticator = TokenAuthenticator(tokens, refresher, FakeCleaner(), SessionBus(), FakeWiper())

        val retried = authenticator.authenticate(null, unauthorized("viejo"))

        assertNotNull(retried)
        assertEquals("Bearer nuevo", retried?.header("Authorization"))
    }

    @Test
    fun `sin refresh token no reintenta y limpia la sesion`() {
        val tokens = SessionTokens().apply { set("viejo", null) }
        val cleaner = FakeCleaner()
        val bus = SessionBus()
        val wiper = FakeWiper()
        val authenticator = TokenAuthenticator(
            tokens,
            object : TokenRefresher {
                override fun refreshSync(refreshToken: String) = RefreshOutcome.REJECTED
            },
            cleaner,
            bus,
            wiper,
        )

        assertNull(authenticator.authenticate(null, unauthorized("viejo")))
        assertNull(tokens.accessToken)
        assertEquals(true, cleaner.cleared)
        assertEquals(1, bus.revoked.value)
        assertEquals(1, wiper.calls)
    }

    @Test
    fun `un refresh rechazado por el servidor revoca la sesion y borra los datos`() {
        val tokens = SessionTokens().apply { set("viejo", "refresh-1") }
        val cleaner = FakeCleaner()
        val bus = SessionBus()
        val wiper = FakeWiper()
        val authenticator = TokenAuthenticator(
            tokens,
            object : TokenRefresher {
                override fun refreshSync(refreshToken: String) = RefreshOutcome.REJECTED
            },
            cleaner,
            bus,
            wiper,
        )

        assertNull(authenticator.authenticate(null, unauthorized("viejo")))
        assertEquals(1, bus.revoked.value)
        assertEquals(1, wiper.calls)
    }

    @Test
    fun `un refresh no concluyente no revoca la sesion`() {
        val tokens = SessionTokens().apply { set("viejo", "refresh-1") }
        val cleaner = FakeCleaner()
        val bus = SessionBus()
        val wiper = FakeWiper()
        val authenticator = TokenAuthenticator(
            tokens,
            object : TokenRefresher {
                // why: un timeout o un 5xx del refresh no puede cerrar la sesion — #48
                override fun refreshSync(refreshToken: String) = RefreshOutcome.INCONCLUSIVE
            },
            cleaner,
            bus,
            wiper,
        )

        assertNull(authenticator.authenticate(null, unauthorized("viejo")))
        assertEquals("viejo", tokens.accessToken)
        assertEquals(false, cleaner.cleared)
        assertEquals(0, bus.revoked.value)
        assertEquals(0, wiper.calls)
    }

    @Test
    fun `dos 401 concurrentes disparan un solo refresh`() {
        val tokens = SessionTokens().apply { set("viejo", "refresh-1") }
        val calls = AtomicInteger(0)
        val refresher = object : TokenRefresher {
            override fun refreshSync(refreshToken: String): RefreshOutcome {
                calls.incrementAndGet()
                Thread.sleep(100)
                tokens.set("nuevo", "refresh-2")
                return RefreshOutcome.REFRESHED
            }
        }
        val authenticator = TokenAuthenticator(tokens, refresher, FakeCleaner(), SessionBus(), FakeWiper())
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

private class FakeWiper : SessionDataWiper {
    var calls = 0

    override suspend fun wipe() {
        calls += 1
    }
}
