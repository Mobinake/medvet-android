package com.medvet.android.feature.auth

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.AuthGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val submitting: Boolean = false,
    val error: ApiFailure? = null,
    val missingFields: Boolean = false,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val auth: AuthGateway,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        LoginUiState(username = savedStateHandle[USERNAME_KEY] ?: ""),
    )
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        savedStateHandle[USERNAME_KEY] = value
        _uiState.update { it.copy(username = value, error = null, missingFields = false) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, error = null, missingFields = false) }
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

    private companion object {
        const val USERNAME_KEY = "username"
    }
}
