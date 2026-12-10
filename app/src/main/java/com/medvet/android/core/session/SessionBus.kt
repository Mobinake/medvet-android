package com.medvet.android.core.session

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class SessionBus @Inject constructor() {
    private val _revoked = MutableStateFlow(0)
    val revoked: StateFlow<Int> = _revoked.asStateFlow()

    fun notifyRevoked() {
        _revoked.value += 1
    }
}
