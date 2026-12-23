package com.medvet.android.feature.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.local.StockBatchEntity
import com.medvet.android.data.local.StockMovementEntity
import com.medvet.android.data.local.StockRules

@Composable
fun StockDetailScreen(
    canChange: Boolean,
    canMove: Boolean,
    onEdit: (Int) -> Unit,
    onNewMovement: (Int) -> Unit,
    onDeactivated: () -> Unit,
    viewModel: StockDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmDeactivate by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.deactivated) {
        if (state.deactivated) onDeactivated()
    }

    val product = state.product
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (product == null) {
            // why: si el primer refresh falla sin cache, el error del view model es mas util que
            // "no encontrado"; el mensaje de carga solo aplica mientras `loading` — #16
            val messageRes = state.errorRes
                ?: if (state.loading) R.string.stock_detail_loading else R.string.error_not_found
            Text(text = stringResource(messageRes))
            return@Column
        }

        Text(text = product.name, style = MaterialTheme.typography.titleMedium)
        Text(
            text = "${product.categoryName} · ${product.unitName}",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.stock_detail_stock,
                    stockQuantityLabel(product.stockQuantity),
                    product.unitName,
                ),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.stock_detail_min, stockQuantityLabel(product.minStock)),
                style = MaterialTheme.typography.bodySmall,
            )
            if (state.isLowStock) {
                Text(
                    text = stringResource(R.string.stock_low_badge),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (product.isMedication) {
            Text(text = stringResource(R.string.stock_medication_badge), style = MaterialTheme.typography.labelSmall)
        }
        product.barcode?.takeIf { it.isNotBlank() }?.let { barcode ->
            Text(
                text = stringResource(R.string.stock_barcode_label, barcode),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (canMove) {
                Button(onClick = { onNewMovement(product.id) }) {
                    Text(stringResource(R.string.stock_detail_new_movement))
                }
            }
            if (canChange) {
                OutlinedButton(onClick = { onEdit(product.id) }) {
                    Text(stringResource(R.string.stock_detail_edit))
                }
                OutlinedButton(onClick = { confirmDeactivate = true }, enabled = !state.refreshing) {
                    Text(stringResource(R.string.stock_detail_deactivate))
                }
            }
        }

        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
            state.errorDetail?.let { detail ->
                Text(text = detail, style = MaterialTheme.typography.bodySmall)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.stock_detail_batches),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (state.batches.isEmpty()) {
                item { Text(stringResource(R.string.stock_detail_batches_empty)) }
            }
            items(state.batches, key = { it.id }) { batch ->
                StockBatchRow(batch = batch, isFifoFirst = batch.id == state.fifoBatchId)
            }

            item {
                Text(
                    text = stringResource(R.string.stock_detail_movements),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (state.movements.isEmpty()) {
                item { Text(stringResource(R.string.stock_detail_movements_empty)) }
            }
            items(state.movements, key = { it.id }) { movement -> StockMovementRow(movement = movement) }
        }
    }

    if (confirmDeactivate) {
        AlertDialog(
            onDismissRequest = { confirmDeactivate = false },
            title = { Text(stringResource(R.string.stock_detail_deactivate_confirm_title)) },
            text = { Text(stringResource(R.string.stock_detail_deactivate_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeactivate = false
                        viewModel.deactivate()
                    },
                ) {
                    Text(stringResource(R.string.stock_detail_deactivate))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeactivate = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun StockBatchRow(batch: StockBatchEntity, isFifoFirst: Boolean) {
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.stock_detail_lot, batch.lotNumber),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isFifoFirst) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    if (isFifoFirst) {
                        Text(
                            text = stringResource(R.string.stock_detail_fifo_first),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Text(
                    text = stockQuantityLabel(batch.quantity),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            batch.expiryDate?.takeIf { it.isNotBlank() }?.let { expiry ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.stock_detail_expiry, expiry),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (batch.isExpired) {
                        Text(
                            text = stringResource(R.string.stock_detail_expired),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    } else if (StockRules.isExpiring(expiry)) {
                        Text(
                            text = stringResource(R.string.stock_detail_expiring_badge),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StockMovementRow(movement: StockMovementEntity) {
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
                    text = stringResource(movementTypeLabelRes(movement.movementType)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stockQuantityLabel(movement.quantity),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(text = movement.date, style = MaterialTheme.typography.bodySmall)
            movement.reference?.takeIf { it.isNotBlank() }?.let { reference ->
                Text(text = reference, style = MaterialTheme.typography.bodySmall)
            }
            movement.stockAfter?.let { after ->
                Text(
                    text = stringResource(
                        R.string.stock_detail_stock,
                        stockQuantityLabel(after),
                        "",
                    ).trim(),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
