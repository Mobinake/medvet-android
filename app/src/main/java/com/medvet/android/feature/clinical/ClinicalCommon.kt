package com.medvet.android.feature.clinical

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.medvet.android.R
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.feature.clients.syncLabel

internal fun parseAmount(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()

internal fun syncStatusOf(value: String): SyncStatus? =
    runCatching { SyncStatus.valueOf(value) }.getOrNull()

internal fun timelineKindLabel(kind: String): Int = when (kind) {
    "consultation" -> R.string.clinical_kind_consultation
    "vaccine" -> R.string.clinical_kind_vaccine
    else -> R.string.clinical_kind_exam
}

@Composable
internal fun Selector(
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String?,
    onSelect: (String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selectedName = options.firstOrNull { it.first == selectedKey }?.second

    Box {
        TextButton(onClick = { open = true }) {
            Text(if (selectedName == null) "$label: -" else "$label: $selectedName")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        onSelect(key)
                    },
                )
            }
        }
    }
}

@Composable
internal fun TimelineCard(
    row: TimelineRow,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        androidx.compose.foundation.layout.Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(timelineKindLabel(row.kind)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(row.date, style = MaterialTheme.typography.labelMedium)
            }
            Text(row.title, style = MaterialTheme.typography.titleSmall)
            if (row.detail.isNotBlank()) {
                Text(row.detail, style = MaterialTheme.typography.bodySmall)
            }
            val cost = row.serviceCost
            if (!cost.isNullOrBlank()) {
                Text(
                    text = if (row.paid) {
                        stringResource(R.string.clinical_cost_paid, cost)
                    } else {
                        stringResource(R.string.clinical_cost, cost)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            syncStatusOf(row.syncStatus)?.let { status ->
                syncLabel(status)?.let { label ->
                    Text(
                        text = stringResource(label),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == SyncStatus.FAILED_CONFLICT) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                    )
                }
            }
            if (canRetry && row.syncStatus == SyncStatus.FAILED_CONFLICT.name) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
            TextButton(onClick = onOpen) { Text(stringResource(R.string.clinical_detail_open)) }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}
