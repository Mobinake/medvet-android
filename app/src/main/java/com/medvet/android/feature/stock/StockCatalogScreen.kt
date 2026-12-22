package com.medvet.android.feature.stock

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.local.ProductEntity

@Composable
fun StockCatalogScreen(
    canAdd: Boolean,
    onOpenProduct: (Int) -> Unit,
    onNewProduct: () -> Unit,
    onOpenAlerts: () -> Unit,
    viewModel: StockCatalogViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }

    if (scanning) {
        BarcodeScannerDialog(
            onDismiss = { scanning = false },
            onScanned = { code ->
                scanning = false
                viewModel.onQueryChange(code)
            },
        )
    }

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
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = {
                    Text(
                        text = stringResource(R.string.stock_search_hint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { scanning = true }) {
                Text(stringResource(R.string.stock_scan_button))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canAdd) {
                Button(onClick = onNewProduct) {
                    Text(stringResource(R.string.stock_new))
                }
            }
            OutlinedButton(onClick = onOpenAlerts) {
                Text(stringResource(R.string.stock_alerts))
            }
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.categoryId == null,
                onClick = { viewModel.selectCategory(null) },
                label = { Text(stringResource(R.string.stock_all_categories)) },
            )
            state.categories.forEach { category ->
                FilterChip(
                    selected = state.categoryId == category.id,
                    onClick = { viewModel.selectCategory(category.id) },
                    label = { Text(category.name) },
                )
            }
        }
        if (state.lowStockCount > 0) {
            Text(
                text = stringResource(R.string.stock_low_count, state.lowStockCount),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
            state.errorDetail?.let { detail ->
                Text(text = detail, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.products.isEmpty() && !state.loading) {
            Text(stringResource(R.string.stock_empty))
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.products, key = { it.id }) { product ->
                StockProductRow(product = product, onOpen = { onOpenProduct(product.id) })
            }
        }
    }
}

@Composable
private fun StockProductRow(product: ProductEntity, onOpen: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = product.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (product.isLowStock()) {
                    Text(
                        text = stringResource(R.string.stock_low_badge),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(
                text = "${product.categoryName} · ${product.unitName}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(
                    R.string.stock_detail_stock,
                    stockQuantityLabel(product.stockQuantity),
                    product.unitName,
                ) + " · " + stringResource(R.string.stock_detail_min, stockQuantityLabel(product.minStock)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.stock_price_label, stockPriceLabel(product.salePrice)),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (product.isMedication) {
                Text(
                    text = stringResource(R.string.stock_medication_badge),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            product.barcode?.takeIf { it.isNotBlank() }?.let { barcode ->
                Text(
                    text = stringResource(R.string.stock_barcode_label, barcode),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(
                onClick = onOpen,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .minimumInteractiveComponentSize(),
            ) {
                Text(stringResource(R.string.clinical_detail_open))
            }
        }
    }
}
