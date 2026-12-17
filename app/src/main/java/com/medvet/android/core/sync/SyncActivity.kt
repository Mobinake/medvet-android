package com.medvet.android.core.sync

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Marca el tramo en que `SyncEngine` esta ejecutando un ciclo push+pull. */
@Singleton
class SyncActivity @Inject constructor() {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun set(active: Boolean) {
        _running.value = active
    }
}
