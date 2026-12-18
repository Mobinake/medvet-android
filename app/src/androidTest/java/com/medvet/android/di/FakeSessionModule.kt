package com.medvet.android.di

import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionCleaner
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.session.SignupData
import com.medvet.android.core.session.SessionStorage
import com.medvet.android.core.session.StoredSession
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Doble de prueba de [AuthGateway]: no toca red ni almacenamiento, y expone qué se le pidió.
 */
@Singleton
class FakeAuthGateway @Inject constructor() : AuthGateway {
    private val _state = MutableStateFlow<SessionState>(SessionState.LoggedOut)
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Resultado que devuelve [login]; por defecto entra como si las credenciales fueran válidas. */
    var loginResult: Result<Unit> = Result.success(Unit)

    val loginAttempts = CopyOnWriteArrayList<Pair<String, String>>()

    var signupOpen: Boolean = false
    var signupResult: Result<Unit> = Result.success(Unit)
    val signupAttempts = CopyOnWriteArrayList<SignupData>()

    override suspend fun bootstrap() = Unit

    override suspend fun login(username: String, password: String): Result<Unit> {
        loginAttempts += username to password
        return loginResult
    }

    override suspend fun signupOpen(): Result<Boolean> = Result.success(signupOpen)

    override suspend fun signup(data: SignupData): Result<Unit> {
        signupAttempts += data
        return signupResult
    }

    override suspend fun logout() {
        _state.value = SessionState.LoggedOut
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun refreshProfile() = Unit

    override suspend fun overrideServerUrl(url: String): Boolean = true
}

/**
 * why: al desinstalar SessionModule hay que reponer también el storage de sesión que consumen
 * TokenAuthenticator y RetrofitTokenRefresher, o el grafo de Hilt no compila — #18
 */
@Singleton
class FakeSessionStorage @Inject constructor() : SessionStorage, SessionCleaner {
    private var stored: StoredSession? = null

    override suspend fun read(): StoredSession? = stored

    override suspend fun write(session: StoredSession) {
        stored = session
    }

    override suspend fun updateTokens(session: StoredSession) {
        stored = session
    }

    override suspend fun clearStored() {
        stored = null
    }
}

/** Server URL en memoria: el login de debug lee la URL guardada al entrar. */
@Singleton
class FakeServerUrlStorage @Inject constructor() : ServerUrlStorage {
    private var url: String? = null

    override suspend fun read(): String? = url

    override suspend fun write(url: String) {
        this.url = url
    }
}

/**
 * why: @UninstallModules saca SessionModule del grafo, así que este módulo repone los cuatro
 * bindings que exponía con dobles que no tocan red ni disco — #18
 */
@Module
@InstallIn(SingletonComponent::class)
object FakeSessionModule {
    @Provides
    @Singleton
    fun provideAuthGateway(fake: FakeAuthGateway): AuthGateway = fake

    @Provides
    @Singleton
    fun provideSessionStorage(fake: FakeSessionStorage): SessionStorage = fake

    @Provides
    @Singleton
    fun provideSessionCleaner(fake: FakeSessionStorage): SessionCleaner = fake

    @Provides
    @Singleton
    fun provideServerUrlStorage(fake: FakeServerUrlStorage): ServerUrlStorage = fake
}
