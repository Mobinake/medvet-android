package com.medvet.android.core.network

import com.medvet.android.core.session.SessionBus
import com.medvet.android.core.session.SessionCleaner
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

interface TokenRefresher {
    fun refreshSync(refreshToken: String): Boolean
}

@Singleton
class TokenAuthenticator @Inject constructor(
    private val tokens: SessionTokens,
    private val refresher: TokenRefresher,
    private val store: SessionCleaner,
    private val sessionBus: SessionBus,
) : Authenticator {
    private val refreshMutex = Mutex()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.priorResponse != null) return null

        val failedAuthorization = response.request.header("Authorization") ?: return null
        val failedToken = failedAuthorization.removePrefix("Bearer ").trim()

        return runBlocking {
            refreshMutex.withLock {
                val current = tokens.accessToken
                if (!current.isNullOrBlank() && current != failedToken) {
                    return@withLock response.request.withBearer(current)
                }
                val refresh = tokens.refreshToken
                if (refresh.isNullOrBlank()) {
                    revokeSession()
                    return@withLock null
                }
                if (!refresher.refreshSync(refresh)) {
                    revokeSession()
                    return@withLock null
                }
                val renewed = tokens.accessToken ?: return@withLock null
                response.request.withBearer(renewed)
            }
        }
    }

    private suspend fun revokeSession() {
        tokens.clear()
        store.clearStored()
        sessionBus.notifyRevoked()
    }

    private fun Request.withBearer(token: String): Request =
        newBuilder().header("Authorization", "Bearer $token").build()
}
