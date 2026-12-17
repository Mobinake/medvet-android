package com.medvet.android.feature.stock

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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

@Composable
fun StockProductFormScreen(
    onDone: () -> Unit,
    viewModel: StockProductFormViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.saved) {
        if (state.saved) onDone()
    }

    if (scanning) {
        BarcodeScannerDialog(
            onDismiss = { scanning = false },
            onScanned = { code ->
                scanning = false
                viewModel.onBarcodeChange(code)
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // why: bajo enableEdgeToEdge el teclado tapaba los campos y los botones del final — #80
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                if (state.isEdit) R.string.stock_product_title_edit else R.string.stock_product_title_new,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        // why: mientras carga el detalle remoto el formulario ignora el tipeo; hay que verlo y no
        // poder escribir encima de datos que todavía no llegaron — #80
        if (state.loading) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.stock_detail_loading),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (!state.catalogReady && !state.loading) {
            Text(
                text = stringResource(R.string.stock_catalog_empty),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedTextField(
            value = state.name,
            onValueChange = viewModel::onNameChange,
            enabled = !state.loading,
            label = { Text(stringResource(R.string.stock_field_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(text = stringResource(R.string.stock_field_category), style = MaterialTheme.typography.labelLarge)
        // why: el catalogo no tiene tope; en pantallas angostas la fila debe poder desplazarse
        // para no dejar opciones inalcanzables — #16
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.categories.forEach { category ->
                FilterChip(
                    selected = state.categoryId == category.id,
                    onClick = { viewModel.selectCategory(category.id) },
                    enabled = !state.loading,
                    label = { Text(category.name) },
                )
            }
        }

        Text(text = stringResource(R.string.stock_field_unit), style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.units.forEach { unit ->
                FilterChip(
                    selected = state.unitId == unit.id,
                    onClick = { viewModel.selectUnit(unit.id) },
                    enabled = !state.loading,
                    label = { Text(unit.name) },
                )
            }
        }

        OutlinedTextField(
            value = state.description,
            onValueChange = viewModel::onDescriptionChange,
            enabled = !state.loading,
            label = { Text(stringResource(R.string.stock_field_description)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.costPrice,
                onValueChange = viewModel::onCostChange,
                enabled = !state.loading,
                label = { Text(stringResource(R.string.stock_field_cost)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.salePrice,
                onValueChange = viewModel::onSaleChange,
                enabled = !state.loading,
                label = { Text(stringResource(R.string.stock_field_sale)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.minStock,
                onValueChange = viewModel::onMinStockChange,
                enabled = !state.loading,
                label = { Text(stringResource(R.string.stock_field_min_stock)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (state.canEditStock) {
                OutlinedTextField(
                    value = state.initialStock,
                    onValueChange = viewModel::onInitialStockChange,
                    enabled = !state.loading,
                    label = { Text(stringResource(R.string.stock_field_initial_stock)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (!state.canEditStock) {
            Text(
                text = stringResource(R.string.stock_stock_readonly),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.barcode,
                onValueChange = viewModel::onBarcodeChange,
                enabled = !state.loading,
                label = { Text(stringResource(R.string.stock_field_barcode)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { scanning = true }, enabled = !state.loading) {
                Text(stringResource(R.string.stock_scan_button))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = state.isMedication,
                onCheckedChange = viewModel::onMedicationChange,
                enabled = !state.loading,
            )
            Text(stringResource(R.string.stock_field_is_medication))
        }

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
            Button(onClick = viewModel::save, enabled = !state.loading && !state.saving) {
                Text(
                    stringResource(
                        if (state.saving) R.string.stock_saving else R.string.stock_save,
                    ),
                )
            }
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.stock_cancel))
            }
        }
    }
}

