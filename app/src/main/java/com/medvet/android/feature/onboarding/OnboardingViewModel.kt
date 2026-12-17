package com.medvet.android.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.datastore.OnboardingPreferences
import com.medvet.android.domain.model.UserRole
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(val visible: Boolean = false)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val preferences: OnboardingPreferences,
) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    private var bound = false
    private var role: UserRole? = null

    fun bind(newRole: UserRole?) {
        if (bound && role == newRole) return
        bound = true
        role = newRole
        viewModelScope.launch {
            val completed = preferences.isCompleted(newRole)
            _state.update { it.copy(visible = !completed) }
        }
    }

    fun dismiss() {
        _state.update { it.copy(visible = false) }
        val current = role
        viewModelScope.launch { preferences.markCompleted(current) }
    }

    fun restart() {
        if (!bound) return
        _state.update { it.copy(visible = true) }
        val current = role
        viewModelScope.launch { preferences.reset(current) }
    }
}
