package com.medvet.android.core.session

import com.medvet.android.core.datastore.ServerUrlStore
import com.medvet.android.core.network.ApiEndpoint
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.SessionTokens
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import retrofit2.HttpException

@Singleton
class SessionRepository @Inject constructor(
    private val api: MedVetApi,
    @param:Named("plain") private val plainApi: MedVetApi,
    private val store: SessionStore,
    private val tokens: SessionTokens,
    private val endpoint: ApiEndpoint,
    private val serverUrlStore: ServerUrlStore,
    private val json: Json,
) : AuthGateway {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    private val bootstrapped = AtomicBoolean(false)

    override suspend fun bootstrap() {
        if (!bootstrapped.compareAndSet(false, true)) return
        serverUrlStore.read()?.let { endpoint.override(it) }

        val stored = store.read()
        if (stored == null) {
            _state.value = SessionState.LoggedOut
            return
        }
        tokens.set(stored.accessToken, stored.refreshToken)

        val cached = runCatching { json.decodeFromString<MeDto>(stored.userJson) }.getOrNull()
        _state.value = cached?.let { SessionState.LoggedIn(it.toAccount()) } ?: SessionState.LoggedOut

        runCatching {
            val me = api.me()
            store.write(stored.copy(userJson = json.encodeToString(me)))
            _state.value = SessionState.LoggedIn(me.toAccount())
        }.onFailure { failure ->
            if (failure.toApiFailure() is ApiFailure.Unauthorized) {
                clearLocalSession()
            }
        }
    }

    override suspend fun login(username: String, password: String): Result<Unit> {
        return try {
            val response = plainApi.login(LoginRequestDto(username.trim(), password))
            tokens.set(response.accessToken, response.refreshToken)
            val me = api.me()
            store.write(
                StoredSession(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken,
                    userJson = json.encodeToString(me),
                ),
            )
            _state.value = SessionState.LoggedIn(me.toAccount())
            Result.success(Unit)
        } catch (error: HttpException) {
            val failure = if (error.code() == 401) ApiFailure.InvalidCredentials() else error.toApiFailure()
            Result.failure(failure)
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
    }

    override suspend fun logout() {
        val refresh = tokens.refreshToken
        if (refresh != null) {
            runCatching { api.logout(RefreshRequestDto(refresh)) }
        }
        clearLocalSession()
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> {
        return try {
            api.changePassword(ChangePasswordRequestDto(currentPassword, newPassword))
            Result.success(Unit)
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
    }

    override suspend fun refreshProfile() {
        runCatching {
            val me = api.me()
            val stored = store.read()
            if (stored != null) {
                store.write(stored.copy(userJson = json.encodeToString(me)))
            }
            _state.value = SessionState.LoggedIn(me.toAccount())
        }.onFailure { failure ->
            if (failure.toApiFailure() is ApiFailure.Unauthorized) {
                clearLocalSession()
            }
        }
    }

    override suspend fun overrideServerUrl(url: String): Boolean {
        if (!endpoint.override(url)) return false
        serverUrlStore.write(url.trim())
        return true
    }

    private suspend fun clearLocalSession() {
        tokens.clear()
        store.clear()
        _state.value = SessionState.LoggedOut
    }
}
