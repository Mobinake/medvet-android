package com.medvet.android.core.session

import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.network.ApiEndpoint
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.SessionTokens
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.sync.SessionDataWiper
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.ChangePasswordRequestDto
import com.medvet.android.data.remote.dto.LoginRequestDto
import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.RefreshRequestDto
import com.medvet.android.data.remote.dto.SignupRequestDto
import dagger.Lazy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import retrofit2.HttpException

@Singleton
class SessionRepository @Inject constructor(
    private val api: MedVetApi,
    @param:Named("plain") private val plainApi: MedVetApi,
    private val store: SessionStorage,
    private val tokens: SessionTokens,
    private val endpoint: ApiEndpoint,
    private val serverUrlStore: ServerUrlStorage,
    private val json: Json,
    private val sessionBus: SessionBus,
    private val wiper: SessionDataWiper,
    // why: Lazy corta el ciclo Hilt AuthGateway -> SyncScheduler -> SyncEngine -> AuthGateway
    private val sync: Lazy<SyncTrigger>,
) : AuthGateway {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    private val bootstrapMutex = Mutex()
    private var bootstrapped = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            sessionBus.revoked.drop(1).collect {
                tokens.clear()
                _state.value = SessionState.LoggedOut
            }
        }
    }

    override suspend fun bootstrap() {
        bootstrapMutex.withLock {
            if (bootstrapped) return@withLock
            bootstrapped = true
            serverUrlStore.read()?.let { endpoint.override(it) }

            val stored = store.read()
            if (stored == null) {
                _state.value = SessionState.LoggedOut
                return@withLock
            }
            tokens.set(stored.accessToken, stored.refreshToken)

            val cached = runCatching { json.decodeFromString<MeDto>(stored.userJson) }.getOrNull()
            _state.value = cached?.let { SessionState.LoggedIn(it.toAccount()) } ?: SessionState.LoggedOut

            runCatching {
                val me = api.me()
                store.write(stored.copy(userJson = json.encodeToString(me)))
                _state.value = SessionState.LoggedIn(me.toAccount())
                // why: con sesion valida hay que empujar lo pendiente y registrar el sync periodico
                // aunque la app venia cerrada — #48
                sync.get().requestSync()
                sync.get().requestPeriodicSync()
            }.onFailure { failure ->
                if (failure.toApiFailure() is ApiFailure.Unauthorized) {
                    // why: la sesion guardada ya no vale; los datos de la clinica anterior no pueden
                    // quedar en Room ni en adjuntos para el proximo login — #111
                    wiper.wipe()
                    clearLocalSession()
                }
            }
        }
    }

    override suspend fun login(username: String, password: String): Result<Unit> {
        return try {
            val response = plainApi.login(LoginRequestDto(username.trim(), password))
            tokens.set(response.accessToken, response.refreshToken)
            val me = api.me()
            // why: si el que entra es otro usuario, los datos de la clinica anterior no pueden
            // quedar visibles en Room ni en los adjuntos — #48
            if (previousUserId()?.let { it != me.id } == true) {
                wiper.wipe()
            }
            store.write(
                StoredSession(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken,
                    userJson = json.encodeToString(me),
                ),
            )
            _state.value = SessionState.LoggedIn(me.toAccount())
            sync.get().requestSync()
            sync.get().requestPeriodicSync()
            Result.success(Unit)
        } catch (error: HttpException) {
            val failure = if (error.code() == 401) ApiFailure.InvalidCredentials() else error.toApiFailure()
            Result.failure(failure)
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
    }

    override suspend fun signupOpen(): Result<Boolean> {
        return try {
            Result.success(plainApi.signupStatus().signupOpen)
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
    }

    override suspend fun signup(data: SignupData): Result<Unit> {
        return try {
            val response = plainApi.signup(
                SignupRequestDto(
                    username = data.username.trim(),
                    password = data.password.trim(),
                    email = data.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                    fullName = data.fullName.trim(),
                    clinicName = data.clinicName.trim(),
                ),
            )
            tokens.set(response.accessToken, response.refreshToken)
            val me = api.me()
            if (previousUserId()?.let { it != me.id } == true) {
                wiper.wipe()
            }
            store.write(
                StoredSession(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken,
                    userJson = json.encodeToString(me),
                ),
            )
            _state.value = SessionState.LoggedIn(me.toAccount())
            sync.get().requestSync()
            sync.get().requestPeriodicSync()
            Result.success(Unit)
        } catch (error: HttpException) {
            Result.failure(error.toApiFailure())
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
    }

    override suspend fun logout() {
        val refresh = tokens.refreshToken
        if (refresh != null) {
            runCatching { api.logout(RefreshRequestDto(refresh)) }
        }
        // why: al cerrar sesion se borran los datos de la clinica y se corta el sync periodico — #48
        wiper.wipe()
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
            sync.get().requestPeriodicSync()
        }.onFailure { failure ->
            if (failure.toApiFailure() is ApiFailure.Unauthorized) {
                wiper.wipe()
                clearLocalSession()
            }
        }
    }

    override suspend fun overrideServerUrl(url: String): Boolean {
        if (!endpoint.override(url)) return false
        serverUrlStore.write(url.trim())
        return true
    }

    /** Usuario de la sesion guardada, si habia una. */
    private suspend fun previousUserId(): Int? = store.read()?.let { stored ->
        runCatching { json.decodeFromString<MeDto>(stored.userJson).id }.getOrNull()
    }

    private suspend fun clearLocalSession() {
        tokens.clear()
        store.clearStored()
        _state.value = SessionState.LoggedOut
    }
}
