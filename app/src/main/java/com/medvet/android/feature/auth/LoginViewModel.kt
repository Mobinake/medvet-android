package com.medvet.android.feature.auth

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.BuildConfig
import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.data.local.LocalDataCleaner
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val submitting: Boolean = false,
    val error: ApiFailure? = null,
    val missingFields: Boolean = false,
    val serverUrl: String = "",
    val serverUrlError: String? = null,
    val hostChanged: Boolean = false,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: AuthGateway,
    private val serverUrlStore: ServerUrlStorage,
    private val cleaner: LocalDataCleaner,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        LoginUiState(
            username = savedStateHandle.get<String>(USERNAME_KEY) ?: "",
            serverUrl = savedStateHandle.get<String>(SERVER_URL_KEY) ?: BuildConfig.MEDVET_BASE_URL,
        ),
    )
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val stored = serverUrlStore.read() ?: BuildConfig.MEDVET_BASE_URL
            _uiState.update { state ->
                if (savedStateHandle.get<String>(SERVER_URL_KEY) == null) state.copy(serverUrl = stored) else state
            }
        }
    }

    fun onUsernameChange(value: String) {
        savedStateHandle[USERNAME_KEY] = value
        _uiState.update { it.copy(username = value, error = null, missingFields = false) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, error = null, missingFields = false) }
    }

    fun onServerUrlChange(value: String) {
        savedStateHandle[SERVER_URL_KEY] = value
        _uiState.update { it.copy(serverUrl = value, serverUrlError = null) }
    }

    fun submit() {
        val current = _uiState.value
        if (current.username.isBlank() || current.password.isBlank()) {
            _uiState.update { it.copy(missingFields = true) }
            return
        }
        if (current.submitting) return

        _uiState.update { it.copy(submitting = true, error = null, missingFields = false) }
        viewModelScope.launch {
            val result = auth.login(current.username, current.password)
            _uiState.update { state ->
                if (result.isSuccess) {
                    state.copy(submitting = false, password = "")
                } else {
                    state.copy(submitting = false, error = result.exceptionOrNull() as? ApiFailure)
                }
            }
        }
    }

    fun saveServerUrl() {
        val url = _uiState.value.serverUrl.trim()
        if (url.isBlank()) {
            _uiState.update { it.copy(serverUrlError = "Ingresá una URL válida.") }
            return
        }
        viewModelScope.launch {
            if (!auth.overrideServerUrl(url)) {
                _uiState.update { it.copy(serverUrlError = "No se pudo usar esa URL.") }
                return@launch
            }
            // El cambio de host invalida la sesión y los datos locales del host anterior.
            auth.logout()
            withContext(Dispatchers.IO) { cleaner.clearAll() }
            _uiState.update {
                it.copy(
                    serverUrl = url,
                    serverUrlError = null,
                    hostChanged = true,
                    password = "",
                )
            }
        }
    }

    private companion object {
        const val USERNAME_KEY = "username"
        const val SERVER_URL_KEY = "server_url"
    }
}
