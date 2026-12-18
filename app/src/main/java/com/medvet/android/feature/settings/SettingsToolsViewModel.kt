package com.medvet.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.notifications.LocalNotifier
import com.medvet.android.core.notifications.NotificationPreferences
import com.medvet.android.data.repository.CsvExportRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsToolsState(
    val exporting: Boolean = false,
    val exported: File? = null,
    val exportError: Boolean = false,
    val notificationsEnabled: Boolean = false,
    val permissionRequested: Boolean = false,
    val appointmentsEnabled: Boolean = true,
    val boostersEnabled: Boolean = true,
    val documentsEnabled: Boolean = true,
    val syncEnabled: Boolean = true,
)

/**
 * Exportaciones CSV y estado del permiso de notificaciones de Ajustes.
 *
 * why: la app todavia no tiene pantalla de stock; clientes y stock se exportan desde Ajustes, el
 * unico lugar comun para ambos listados — #17
 */
@HiltViewModel
class SettingsToolsViewModel @Inject constructor(
    private val exports: CsvExportRepository,
    private val preferences: NotificationPreferences,
    private val notifier: LocalNotifier,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsToolsState())
    val uiState: StateFlow<SettingsToolsState> = _uiState.asStateFlow()

    init {
        refreshNotifications()
    }

    fun exportClients() = export { exports.exportClients() }

    fun exportProducts() = export { exports.exportProducts() }

    fun refreshNotifications() {
        _uiState.update { it.copy(notificationsEnabled = notifier.canNotify()) }
        viewModelScope.launch {
            val requested = preferences.permissionRequested()
            val appointments = preferences.appointmentsEnabled()
            val boosters = preferences.boostersEnabled()
            val documents = preferences.documentsEnabled()
            val sync = preferences.syncEnabled()
            _uiState.update {
                it.copy(
                    notificationsEnabled = notifier.canNotify(),
                    permissionRequested = requested,
                    appointmentsEnabled = appointments,
                    boostersEnabled = boosters,
                    documentsEnabled = documents,
                    syncEnabled = sync,
                )
            }
        }
    }

    fun setAppointmentsEnabled(enabled: Boolean) {
        _uiState.update { it.copy(appointmentsEnabled = enabled) }
        viewModelScope.launch { preferences.setAppointmentsEnabled(enabled) }
    }

    fun setBoostersEnabled(enabled: Boolean) {
        _uiState.update { it.copy(boostersEnabled = enabled) }
        viewModelScope.launch { preferences.setBoostersEnabled(enabled) }
    }

    fun setSyncEnabled(enabled: Boolean) {
        _uiState.update { it.copy(syncEnabled = enabled) }
        viewModelScope.launch { preferences.setSyncEnabled(enabled) }
    }

    fun setDocumentsEnabled(enabled: Boolean) {
        _uiState.update { it.copy(documentsEnabled = enabled) }
        viewModelScope.launch { preferences.setDocumentsEnabled(enabled) }
    }

    /** Resultado del dialogo de permiso; se recuerda para no volver a pedirlo sin accion del usuario. */
    fun onPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            preferences.setPermissionRequested(true)
            _uiState.update {
                it.copy(
                    notificationsEnabled = granted && notifier.canNotify(),
                    permissionRequested = true,
                )
            }
        }
    }

    fun consumeExport() {
        _uiState.update { it.copy(exported = null, exportError = false) }
    }

    private fun export(block: suspend () -> Result<File>) {
        if (_uiState.value.exporting) return
        _uiState.update { it.copy(exporting = true, exportError = false, exported = null) }
        viewModelScope.launch {
            block().fold(
                onSuccess = { file -> _uiState.update { it.copy(exporting = false, exported = file) } },
                onFailure = { _uiState.update { it.copy(exporting = false, exportError = true) } },
            )
        }
    }
}
