package com.medvet.android.feature.stock

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.repository.MovementType

@Composable
fun StockMovementScreen(
    onDone: () -> Unit,
    viewModel: StockMovementViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.done) {
        if (state.done) onDone()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // why: bajo enableEdgeToEdge el teclado tapaba Nota y los botones del final — #80
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = stringResource(R.string.stock_movement_title), style = MaterialTheme.typography.titleMedium)
        state.product?.let { product ->
            Text(text = product.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.stock_movement_available, state.available),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text(text = stringResource(R.string.stock_movement_type), style = MaterialTheme.typography.labelLarge)
        // why: los cuatro tipos no entran en 360dp; la fila se desplaza en vez de recortarse — #80
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MovementType.entries.forEach { type ->
                FilterChip(
                    selected = state.type == type,
                    onClick = { viewModel.selectType(type) },
                    label = { Text(stringResource(movementTypeLabelRes(type.wire))) },
                )
            }
        }

        OutlinedTextField(
            value = state.quantity,
            onValueChange = viewModel::onQuantityChange,
            label = { Text(stringResource(R.string.stock_movement_quantity)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        state.quantityHintRes?.let { hint ->
            Text(
                text = stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.product?.let { product ->
            state.previewStock?.let { preview ->
                Text(
                    text = stringResource(
                        R.string.stock_movement_preview,
                        state.available,
                        stockQuantityLabel(preview.toPlainString()),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (state.previewBelowMinimum) {
                    Text(
                        text = stringResource(
                            R.string.stock_movement_below_min_warning,
                            stockQuantityLabel(product.minStock),
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (state.type == MovementType.ENTRY) {
            OutlinedTextField(
                value = state.lotNumber,
                onValueChange = viewModel::onLotChange,
                label = { Text(stringResource(R.string.stock_movement_lot)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.expiryDate,
                onValueChange = viewModel::onExpiryChange,
                label = { Text(stringResource(R.string.stock_movement_expiry)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        OutlinedTextField(
            value = state.reference,
            onValueChange = viewModel::onReferenceChange,
            label = { Text(stringResource(R.string.stock_movement_reference)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.note,
            onValueChange = viewModel::onNoteChange,
            label = { Text(stringResource(R.string.stock_movement_note)) },
            modifier = Modifier.fillMaxWidth(),
        )

        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
            state.errorDetail?.let { detail ->
                Text(text = detail, style = MaterialTheme.typography.bodySmall)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = viewModel::submit, enabled = !state.submitting && !state.done) {
                Text(
                    stringResource(
                        if (state.submitting) {
                            R.string.stock_movement_submitting
                        } else {
                            R.string.stock_movement_submit
                        },
                    ),
                )
            }
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.stock_cancel))
            }
        }
    }
}
