package com.medvet.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.BuildConfig
import com.medvet.android.core.datastore.ServerUrlStorage
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.sync.SyncStateStore
import com.medvet.android.data.local.LocalDataCleaner
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.domain.model.ClinicConfig
import com.medvet.android.domain.model.ClinicProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val serverUrl: String = "",
    val serverUrlSaved: Boolean = false,
    val serverUrlInvalid: Boolean = false,
    val clinic: ClinicConfig? = null,
    val clinicLoading: Boolean = false,
    val clinicError: ApiFailure? = null,
    val clinicSaved: Boolean = false,
    val passwordError: ApiFailure? = null,
    val passwordSaved: Boolean = false,
    val passwordSaveEvent: Int = 0,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val auth: AuthGateway,
    private val clinicRepository: ClinicConfigRepository,
    private val serverUrlStore: ServerUrlStorage,
    private val cleaner: LocalDataCleaner,
    private val syncStateStore: SyncStateStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val current = serverUrlStore.read() ?: BuildConfig.MEDVET_BASE_URL
            _uiState.update { it.copy(serverUrl = current) }
        }
        loadClinic()
    }

    fun loadClinic() {
        _uiState.update { it.copy(clinicLoading = true, clinicError = null) }
        viewModelScope.launch {
            clinicRepository.load()
                .onSuccess { config -> _uiState.update { it.copy(clinic = config, clinicLoading = false) } }
                .onFailure { error ->
                    _uiState.update { it.copy(clinicLoading = false, clinicError = error as? ApiFailure) }
                }
        }
    }

    fun saveClinic(
        currencySymbol: String,
        pagination: String,
        documentFooter: String,
        profile: ClinicProfile = ClinicProfile(),
    ) {
        val parsedPagination = pagination.trim().toIntOrNull()?.coerceIn(1, 100) ?: 1
        viewModelScope.launch {
            clinicRepository.update(currencySymbol, parsedPagination, documentFooter, profile)
                .onSuccess { config ->
                    _uiState.update { it.copy(clinic = config, clinicSaved = true, clinicError = null) }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(clinicSaved = false, clinicError = error as? ApiFailure) }
                }
        }
    }

    fun saveServerUrl(url: String) {
        viewModelScope.launch {
            val accepted = auth.overrideServerUrl(url)
            if (accepted) {
                auth.logout()
                cleaner.clearAll()
                syncStateStore.clear()
            }
            _uiState.update {
                it.copy(
                    serverUrl = url,
                    serverUrlSaved = accepted,
                    serverUrlInvalid = !accepted,
                )
            }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String) {
        viewModelScope.launch {
            auth.changePassword(currentPassword, newPassword)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            passwordSaved = true,
                            passwordError = null,
                            passwordSaveEvent = it.passwordSaveEvent + 1,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(passwordSaved = false, passwordError = error as? ApiFailure) }
                }
        }
    }

    fun consumeFlags() {
        _uiState.update {
            it.copy(
                serverUrlSaved = false,
                serverUrlInvalid = false,
                clinicSaved = false,
                passwordSaved = false,
                passwordSaveEvent = 0,
            )
        }
    }
}
