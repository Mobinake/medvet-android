package com.medvet.android.feature.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.local.ProductEntity

@Composable
fun StockAlertsScreen(
    canMove: Boolean,
    onOpenProduct: (Int) -> Unit,
    onNewEntry: (Int) -> Unit,
    viewModel: StockAlertsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = viewModel::refresh,
                enabled = !state.refreshing,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .minimumInteractiveComponentSize(),
            ) {
                Text(stringResource(R.string.stock_refresh))
            }
        }
        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        if (state.isEmpty && !state.loading) {
            Text(stringResource(R.string.stock_alerts_empty))
        }

        val (expiredBatches, upcomingBatches) = partitionExpiringBatches(
            batches = state.expiring,
            daysLeft = viewModel::daysLeft,
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.lowStock.isNotEmpty()) {
                item(key = "low_stock_header") {
                    Text(
                        text = stringResource(R.string.stock_alerts_low),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(state.lowStock, key = { "low_${it.id}" }) { product ->
                    LowStockRow(
                        product = product,
                        canMove = canMove,
                        onOpen = { onOpenProduct(product.id) },
                        onNewEntry = { onNewEntry(product.id) },
                    )
                }
            }

            if (expiredBatches.isNotEmpty()) {
                item(key = "expired_header") {
                    Text(
                        text = stringResource(R.string.stock_alerts_expired),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(expiredBatches, key = { "expired_${it.batchId}" }) { row ->
                    ExpiringRow(
                        row = row,
                        daysLeft = viewModel.daysLeft(row),
                        canMove = canMove,
                        onOpen = { onOpenProduct(row.productId) },
                        onNewEntry = { onNewEntry(row.productId) },
                    )
                }
            }

            if (upcomingBatches.isNotEmpty()) {
                item(key = "expiring_header") {
                    Text(
                        text = stringResource(R.string.stock_alerts_expiring),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(upcomingBatches, key = { "expiring_${it.batchId}" }) { row ->
                    ExpiringRow(
                        row = row,
                        daysLeft = viewModel.daysLeft(row),
                        canMove = canMove,
                        onOpen = { onOpenProduct(row.productId) },
                        onNewEntry = { onNewEntry(row.productId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LowStockRow(
    product: ProductEntity,
    canMove: Boolean,
    onOpen: () -> Unit,
    onNewEntry: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = product.name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = stringResource(
                        R.string.stock_detail_stock,
                        stockQuantityLabel(product.stockQuantity),
                        product.unitName,
                    ) + " · " + stringResource(
                        R.string.stock_detail_min,
                        stockQuantityLabel(product.minStock),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = onOpen,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .minimumInteractiveComponentSize(),
                ) {
                    Text(stringResource(R.string.clinical_detail_open))
                }
                if (canMove) {
                    TextButton(
                        onClick = onNewEntry,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .minimumInteractiveComponentSize(),
                    ) {
                        Text(stringResource(R.string.stock_alerts_new_entry))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpiringRow(
    row: ExpiringBatchRow,
    daysLeft: Long,
    canMove: Boolean,
    onOpen: () -> Unit,
    onNewEntry: () -> Unit,
) {
    val isExpired = daysLeft < 0L
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = row.productName, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = stringResource(R.string.stock_detail_lot, row.lotNumber) +
                        " · " + stockQuantityLabel(row.quantity),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = expiryLabel(row.expiryDate, daysLeft),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isExpired) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = onOpen,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .minimumInteractiveComponentSize(),
                ) {
                    Text(stringResource(R.string.clinical_detail_open))
                }
                if (canMove) {
                    TextButton(
                        onClick = onNewEntry,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .minimumInteractiveComponentSize(),
                    ) {
                        Text(stringResource(R.string.stock_alerts_new_entry))
                    }
                }
            }
        }
    }
}

internal fun partitionExpiringBatches(
    batches: List<ExpiringBatchRow>,
    daysLeft: (ExpiringBatchRow) -> Long,
): Pair<List<ExpiringBatchRow>, List<ExpiringBatchRow>> =
    batches.partition { daysLeft(it) < 0L }

@Composable
private fun expiryLabel(expiryDate: String, daysLeft: Long): String = when {
    daysLeft < 0 -> stringResource(R.string.stock_alerts_expired_days, (-daysLeft).toInt())
    daysLeft == 0L -> stringResource(R.string.stock_alerts_expires_today)
    else -> stringResource(R.string.stock_alerts_days_left_date, daysLeft.toInt(), expiryDate)
}
