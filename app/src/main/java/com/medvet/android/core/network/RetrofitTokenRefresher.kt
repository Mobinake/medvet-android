package com.medvet.android.core.network

import com.medvet.android.core.session.SessionStore
import com.medvet.android.core.session.StoredSession
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.RefreshRequestDto
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking

@Singleton
class RetrofitTokenRefresher @Inject constructor(
    @param:Named("plain") private val plainApi: MedVetApi,
    private val tokens: SessionTokens,
    private val store: SessionStore,
) : TokenRefresher {
    override fun refreshSync(refreshToken: String): Boolean = runBlocking {
        runCatching {
            val response = plainApi.refresh(RefreshRequestDto(refreshToken))
            tokens.set(response.accessToken, response.refreshToken)
            store.updateTokens(
                StoredSession(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken,
                    userJson = "",
                ),
            )
            true
        }.getOrDefault(false)
    }
}
