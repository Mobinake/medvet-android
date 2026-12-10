package com.medvet.android.core.network

import com.medvet.android.core.session.SessionBus
import com.medvet.android.core.session.SessionCleaner
import com.medvet.android.core.sync.SessionDataWiper
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

enum class RefreshOutcome {
    /** Hay tokens nuevos: se puede reintentar la peticion. */
    REFRESHED,

    /** El servidor rechazo el refresh token: la sesion ya no sirve. */
    REJECTED,

    /** No se pudo concluir (red caida, timeout, 5xx): no se revoca la sesion. */
    INCONCLUSIVE,
}

interface TokenRefresher {
    fun refreshSync(refreshToken: String): RefreshOutcome
}

@Singleton
class TokenAuthenticator @Inject constructor(
    private val tokens: SessionTokens,
    private val refresher: TokenRefresher,
    private val store: SessionCleaner,
    private val sessionBus: SessionBus,
    private val wiper: SessionDataWiper,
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
                when (refresher.refreshSync(refresh)) {
                    RefreshOutcome.REFRESHED -> {
                        val renewed = tokens.accessToken ?: return@withLock null
                        response.request.withBearer(renewed)
                    }
                    // why: un timeout o un 5xx del refresh no es motivo para cerrar la sesion del
                    // veterinario; se deja fallar la peticion y el proximo sync reintenta — #48
                    RefreshOutcome.INCONCLUSIVE -> null
                    RefreshOutcome.REJECTED -> {
                        revokeSession()
                        null
                    }
                }
            }
        }
    }

    private suspend fun revokeSession() {
        tokens.clear()
        store.clearStored()
        // why: la revocacion tambien tiene que borrar los datos de la clinica del equipo — #48
        wiper.wipe()
        sessionBus.notifyRevoked()
    }

    private fun Request.withBearer(token: String): Request =
        newBuilder().header("Authorization", "Bearer $token").build()
}
