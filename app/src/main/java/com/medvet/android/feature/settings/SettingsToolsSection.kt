package com.medvet.android.feature.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.core.documents.shareDocument
import com.medvet.android.core.exports.CSV_MIME_TYPE
import com.medvet.android.core.notifications.needsNotificationPermission

/**
 * Exportaciones CSV y permiso de notificaciones dentro de Ajustes.
 *
 * why: no hay pantalla de stock en la app y clientes ya tiene su listado; Ajustes es el unico
 * lugar comun para ambos botones y para habilitar los avisos — #17
 *
 * why: cada exportacion pega contra un endpoint protegido por RBAC; los botones se muestran solo si
 * el rol tiene el permiso de lectura del listado — #78
 */
@Composable
fun SettingsToolsSection(
    canExportClients: Boolean,
    canExportProducts: Boolean,
    viewModel: SettingsToolsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var shareUnavailable by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> viewModel.onPermissionResult(granted) }

    // why: el usuario puede habilitar los avisos desde los ajustes del sistema; al volver hay que releer
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshNotifications() }

    LaunchedEffect(state.exported) {
        val file = state.exported ?: return@LaunchedEffect
        // why: sin app que reciba text/csv el chooser no se abre; hay que avisarlo — #80
        shareUnavailable = !shareDocument(context, file, CSV_MIME_TYPE, subject = file.name)
        viewModel.consumeExport()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canExportClients || canExportProducts) {
            Text(
                stringResource(R.string.settings_data_export),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.settings_export_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            if (canExportClients) {
                Button(
                    onClick = viewModel::exportClients,
                    enabled = !state.exporting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_export_clients))
                }
            }
            if (canExportProducts) {
                Button(
                    onClick = viewModel::exportProducts,
                    enabled = !state.exporting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_export_products))
                }
            }
            if (state.exporting) {
                Text(
                    stringResource(R.string.settings_export_working),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (state.exportError) {
                Text(
                    stringResource(R.string.settings_export_error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (shareUnavailable) {
                Text(
                    stringResource(R.string.settings_export_share_unavailable),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        HorizontalDivider()
        Text(
            stringResource(R.string.settings_notifications),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(
                if (state.notificationsEnabled) {
                    R.string.settings_notifications_enabled
                } else {
                    R.string.settings_notifications_disabled
                },
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!state.notificationsEnabled) {
            // why: tras un rechazo no se vuelve a pedir el permiso sin accion del usuario; el boton
            // lleva a los ajustes del sistema, donde puede habilitarlo — #17
            val needsPermission = needsNotificationPermission(context) && !state.permissionRequested
            Button(
                onClick = {
                    if (needsNotificationPermission(context) && !state.permissionRequested) {
                        permissionLauncher.launch(postNotificationsPermission())
                    } else {
                        openNotificationSettings(context)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (needsPermission) {
                            R.string.settings_notifications_enable
                        } else {
                            R.string.settings_notifications_open_settings
                        },
                    ),
                )
            }
        }
        NotificationCategoryToggle(
            label = stringResource(R.string.settings_notifications_appointments),
            checked = state.appointmentsEnabled,
            onCheckedChange = viewModel::setAppointmentsEnabled,
        )
        NotificationCategoryToggle(
            label = stringResource(R.string.settings_notifications_boosters),
            checked = state.boostersEnabled,
            onCheckedChange = viewModel::setBoostersEnabled,
        )
        NotificationCategoryToggle(
            label = stringResource(R.string.settings_notifications_documents),
            checked = state.documentsEnabled,
            onCheckedChange = viewModel::setDocumentsEnabled,
        )
        NotificationCategoryToggle(
            label = stringResource(R.string.settings_notifications_sync),
            checked = state.syncEnabled,
            onCheckedChange = viewModel::setSyncEnabled,
        )
    }
}

@Composable
private fun NotificationCategoryToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * why: la constante se inlinea desde API 33; aislarla con @RequiresApi mantiene el chequeo de
 * runtime en needsNotificationPermission y deja lint limpio con minSdk 26 — #114
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun postNotificationsPermission(): String = Manifest.permission.POST_NOTIFICATIONS

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
