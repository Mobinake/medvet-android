package com.medvet.android.feature.clinical

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(timelineKindLabel(row.kind)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!row.serviceCost.isNullOrBlank()) {
                        PaymentBadge(paid = row.paid)
                    }
                    Text(row.date, style = MaterialTheme.typography.labelMedium)
                }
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
private fun PaymentBadge(paid: Boolean) {
    val container = if (paid) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val content = if (paid) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(shape = MaterialTheme.shapes.small, color = container) {
        Text(
            text = stringResource(if (paid) R.string.clinical_badge_paid else R.string.clinical_badge_unpaid),
            style = MaterialTheme.typography.labelSmall,
            color = content,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}
