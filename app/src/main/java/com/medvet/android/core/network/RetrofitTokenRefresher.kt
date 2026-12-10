package com.medvet.android.core.network

import com.medvet.android.core.session.SessionStore
import com.medvet.android.core.session.StoredSession
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.RefreshRequestDto
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import retrofit2.HttpException

@Singleton
class RetrofitTokenRefresher @Inject constructor(
    @param:Named("plain") private val plainApi: MedVetApi,
    private val tokens: SessionTokens,
    private val store: SessionStore,
) : TokenRefresher {
    override fun refreshSync(refreshToken: String): RefreshOutcome = runBlocking {
        try {
            val response = plainApi.refresh(RefreshRequestDto(refreshToken))
            tokens.set(response.accessToken, response.refreshToken)
            store.updateTokens(
                StoredSession(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken,
                    userJson = "",
                ),
            )
            RefreshOutcome.REFRESHED
        } catch (error: HttpException) {
            // why: solo un 4xx del endpoint de refresh prueba que el token ya no sirve; un 5xx o un
            // 408 son fallas transitorias y no pueden cerrar la sesion — #48
            when (error.code()) {
                400, 401, 403, 422 -> RefreshOutcome.REJECTED
                else -> RefreshOutcome.INCONCLUSIVE
            }
        } catch (error: IOException) {
            RefreshOutcome.INCONCLUSIVE
        } catch (error: Throwable) {
            RefreshOutcome.INCONCLUSIVE
        }
    }
}
