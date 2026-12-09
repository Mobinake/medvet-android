package com.medvet.android.feature.users

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.repository.UsersRepository
import com.medvet.android.domain.model.UserAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UsersUiState(
    val loading: Boolean = false,
    val items: List<UserAccount> = emptyList(),
    val query: String = "",
    val includeInactive: Boolean = false,
    val error: ApiFailure? = null,
    val saved: Boolean = false,
)

@HiltViewModel
class UsersViewModel @Inject constructor(
    private val repository: UsersRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UsersUiState())
    val uiState: StateFlow<UsersUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        _uiState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val current = _uiState.value
            repository.list(current.query, current.includeInactive)
                .onSuccess { users -> _uiState.update { it.copy(items = users, loading = false) } }
                .onFailure { error ->
                    _uiState.update { it.copy(loading = false, error = error as? ApiFailure) }
                }
        }
    }

    fun onQueryChange(value: String) {
        _uiState.update { it.copy(query = value) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            refresh()
        }
    }

    fun onIncludeInactiveChange(value: Boolean) {
        _uiState.update { it.copy(includeInactive = value) }
        refresh()
    }

    fun createUser(username: String, password: String, email: String?, fullName: String, role: String) {
        viewModelScope.launch {
            repository.create(username, password, email, fullName, role)
                .onSuccess { _uiState.update { it.copy(saved = true, error = null) }; refresh() }
                .onFailure { error ->
                    _uiState.update { it.copy(saved = false, error = error as? ApiFailure) }
                }
        }
    }

    fun updateUser(id: Int, email: String?, fullName: String, role: String) {
        viewModelScope.launch {
            repository.update(id, email, fullName, role)
                .onSuccess { _uiState.update { it.copy(saved = true, error = null) }; refresh() }
                .onFailure { error ->
                    _uiState.update { it.copy(saved = false, error = error as? ApiFailure) }
                }
        }
    }

    fun deactivate(id: Int) {
        viewModelScope.launch {
            repository.deactivate(id)
                .onSuccess { _uiState.update { it.copy(saved = true, error = null) }; refresh() }
                .onFailure { error ->
                    _uiState.update { it.copy(saved = false, error = error as? ApiFailure) }
                }
        }
    }

    fun activate(id: Int) {
        viewModelScope.launch {
            repository.activate(id)
                .onSuccess { _uiState.update { it.copy(saved = true, error = null) }; refresh() }
                .onFailure { error ->
                    _uiState.update { it.copy(saved = false, error = error as? ApiFailure) }
                }
        }
    }

    fun resetPassword(id: Int, newPassword: String) {
        viewModelScope.launch {
            repository.resetPassword(id, newPassword)
                .onSuccess { _uiState.update { it.copy(saved = true, error = null) } }
                .onFailure { error ->
                    _uiState.update { it.copy(saved = false, error = error as? ApiFailure) }
                }
        }
    }

    fun consumeSaved() {
        _uiState.update { it.copy(saved = false) }
    }
}
