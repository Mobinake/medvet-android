package com.medvet.android.feature.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.local.ProductEntity

@Composable
fun StockAlertsScreen(
    onOpenProduct: (Int) -> Unit,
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.stock_alerts_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = viewModel::refresh, enabled = !state.refreshing) {
                Text(stringResource(R.string.stock_refresh))
            }
        }
        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        if (state.isEmpty && !state.loading) {
            Text(stringResource(R.string.stock_alerts_empty))
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.stock_alerts_low),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(state.lowStock) { product ->
                LowStockRow(product = product, onOpen = { onOpenProduct(product.id) })
            }

            item {
                Text(
                    text = stringResource(R.string.stock_alerts_expiring),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(state.expiring) { row ->
                ExpiringRow(row = row, daysLeft = viewModel.daysLeft(row), onOpen = { onOpenProduct(row.productId) })
            }
        }
    }
}

@Composable
private fun LowStockRow(product: ProductEntity, onOpen: () -> Unit) {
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
            TextButton(onClick = onOpen) {
                Text(stringResource(R.string.clinical_detail_open))
            }
        }
    }
}

@Composable
private fun ExpiringRow(row: ExpiringBatchRow, daysLeft: Long, onOpen: () -> Unit) {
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
                )
            }
            TextButton(onClick = onOpen) {
                Text(stringResource(R.string.clinical_detail_open))
            }
        }
    }
}

@Composable
private fun expiryLabel(expiryDate: String, daysLeft: Long): String = when {
    daysLeft < 0 -> stringResource(R.string.stock_alerts_expired_days, (-daysLeft).toInt())
    daysLeft == 0L -> stringResource(R.string.stock_alerts_expires_today)
    else -> stringResource(R.string.stock_alerts_days_left, daysLeft.toInt()) +
        " · " + stringResource(R.string.stock_detail_expiry, expiryDate)
}
