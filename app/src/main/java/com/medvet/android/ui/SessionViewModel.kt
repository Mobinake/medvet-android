package com.medvet.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class SessionViewModel @Inject constructor(private val auth: AuthGateway) : ViewModel() {
    val state: StateFlow<SessionState> = auth.state

    init {
        viewModelScope.launch { auth.bootstrap() }
    }

    fun logout() {
        viewModelScope.launch { auth.logout() }
    }
}
