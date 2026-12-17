package com.medvet.android.feature.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.medvet.android.R

@Composable
fun SyncStatusIndicator(
    state: SyncStatusState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.indicatorVisible) return
    val hasConflicts = state.conflictCount > 0
    val label = when {
        hasConflicts -> stringResource(R.string.sync_indicator_conflicts, state.conflictCount)
        state.syncing -> stringResource(R.string.sync_indicator_syncing)
        else -> stringResource(R.string.sync_indicator_offline)
    }
    val container = if (hasConflicts) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val content = if (hasConflicts) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }
    Surface(
        color = container,
        contentColor = content,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            if (state.pendingCount > 0) {
                Text(
                    text = "${stringResource(R.string.sync_pending)}: ${state.pendingCount}",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(text = "›", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncStatusSheet(
    state: SyncStatusState,
    canViewClients: Boolean,
    canViewAnimals: Boolean,
    canViewAppointments: Boolean,
    onRetry: () -> Unit,
    onOpenClient: (String) -> Unit,
    onOpenAnimal: (String) -> Unit,
    onOpenAppointment: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.sync_sheet_title),
                style = MaterialTheme.typography.titleLarge,
            )
            if (state.offline) {
                Text(
                    text = stringResource(R.string.sync_sheet_offline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = stringResource(R.string.sync_sheet_pending_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.pendingCount > 0) {
                Text(
                    text = stringResource(R.string.sync_sheet_pending_create, state.pendingCreate),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.sync_sheet_pending_update, state.pendingUpdate),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    text = stringResource(R.string.sync_sheet_pending_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            Text(
                text = stringResource(R.string.sync_sheet_conflicts_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.conflicts.isEmpty()) {
                Text(
                    text = stringResource(R.string.sync_sheet_conflicts_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.conflicts.forEach { item ->
                    ConflictCard(
                        item = item,
                        canViewClients = canViewClients,
                        canViewAnimals = canViewAnimals,
                        canViewAppointments = canViewAppointments,
                        onOpenClient = onOpenClient,
                        onOpenAnimal = onOpenAnimal,
                        onOpenAppointment = onOpenAppointment,
                    )
                }
            }
            if (!state.offline && !state.syncing && state.pendingCount == 0 && state.conflicts.isEmpty()) {
                Text(
                    text = stringResource(R.string.sync_sheet_all_synced),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onRetry,
                enabled = !state.offline && !state.syncing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.sync_sheet_retry_now))
            }
        }
    }
}

@Composable
private fun ConflictCard(
    item: SyncConflictItem,
    canViewClients: Boolean,
    canViewAnimals: Boolean,
    canViewAppointments: Boolean,
    onOpenClient: (String) -> Unit,
    onOpenAnimal: (String) -> Unit,
    onOpenAppointment: (String) -> Unit,
) {
    val target = syncRecordTarget(
        entityType = item.entityType,
        canViewClients = canViewClients,
        canViewAnimals = canViewAnimals,
        canViewAppointments = canViewAppointments,
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(item.entityLabelRes),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(item.operationLabelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(item.reasonRes),
                style = MaterialTheme.typography.bodySmall,
            )
            if (target != null) {
                TextButton(
                    onClick = {
                        when (target) {
                            SyncRecordTarget.CLIENT -> onOpenClient(item.entityLocalId)
                            SyncRecordTarget.ANIMAL -> onOpenAnimal(item.entityLocalId)
                            SyncRecordTarget.APPOINTMENT -> onOpenAppointment(item.entityLocalId)
                        }
                    },
                ) {
                    Text(stringResource(R.string.sync_sheet_open_record))
                }
            }
        }
    }
}
