package com.medvet.android.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SignupData
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SignupUiState(
    val username: String = "",
    val password: String = "",
    val email: String = "",
    val fullName: String = "",
    val clinicName: String = "",
    val submitting: Boolean = false,
    val error: ApiFailure? = null,
    val missingFields: Boolean = false,
    val passwordTooShort: Boolean = false,
    val invalidEmail: Boolean = false,
)

@HiltViewModel
class SignupViewModel @Inject constructor(
    private val auth: AuthGateway,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SignupUiState())
    val uiState: StateFlow<SignupUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        _uiState.update { it.copy(username = value, error = null, missingFields = false) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, error = null, missingFields = false, passwordTooShort = false) }
    }

    fun onEmailChange(value: String) {
        _uiState.update { it.copy(email = value, error = null, invalidEmail = false) }
    }

    fun onFullNameChange(value: String) {
        _uiState.update { it.copy(fullName = value, error = null) }
    }

    fun onClinicNameChange(value: String) {
        _uiState.update { it.copy(clinicName = value, error = null, missingFields = false) }
    }

    fun submit() {
        val current = _uiState.value
        if (current.submitting) return

        val username = current.username.trim()
        val password = current.password.trim()
        val clinicName = current.clinicName.trim()
        val email = current.email.trim()
        val missing = username.isEmpty() || password.isEmpty() || clinicName.isEmpty()
        val tooShort = password.isNotEmpty() && password.length < MIN_PASSWORD_LENGTH
        val badEmail = email.isNotEmpty() && !isValidEmail(email)
        if (missing || tooShort || badEmail) {
            _uiState.update {
                it.copy(
                    missingFields = missing,
                    passwordTooShort = tooShort,
                    invalidEmail = badEmail,
                    error = null,
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                submitting = true,
                error = null,
                missingFields = false,
                passwordTooShort = false,
                invalidEmail = false,
            )
        }
        viewModelScope.launch {
            val result = auth.signup(
                SignupData(
                    username = username,
                    password = password,
                    email = email.takeIf { it.isNotEmpty() },
                    fullName = current.fullName.trim(),
                    clinicName = clinicName,
                ),
            )
            _uiState.update { state ->
                if (result.isSuccess) {
                    state.copy(submitting = false, password = "")
                } else {
                    state.copy(submitting = false, error = result.exceptionOrNull()?.toApiFailure())
                }
            }
        }
    }

    private fun isValidEmail(value: String): Boolean {
        val at = value.indexOf('@')
        if (at <= 0) return false
        val domain = value.substring(at + 1)
        return domain.contains(".")
    }

    private companion object {
        const val MIN_PASSWORD_LENGTH = 8
    }
}
