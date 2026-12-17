package com.medvet.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.repository.InvoiceSerieDraft
import kotlinx.coroutines.delay

/** Tiempo que el aviso de guardado queda visible antes de consumirse. */
private const val SAVED_CONFIRMATION_VISIBLE_MS = 3_000L

@Composable
fun InvoiceSeriesScreen(
    canAdd: Boolean,
    canChange: Boolean,
    canDelete: Boolean,
    viewModel: InvoiceSeriesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editorId by rememberSaveable { mutableStateOf<Int?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<Int?>(null) }

    val editing = state.series.firstOrNull { it.id == editorId }
    val deleting = state.series.firstOrNull { it.id == deletingId }

    // why: el dialogo se cierra solo cuando el servidor acepto la serie; si falla queda abierto
    // con el error para no perder lo escrito — #14
    LaunchedEffect(state.saved) {
        if (state.saved) {
            creating = false
            editorId = null
            // why: consumir el flag en el mismo frame ocultaba el aviso de guardado antes del
            // primer dibujo; se muestra unos segundos y recien despues se limpia — #77
            delay(SAVED_CONFIRMATION_VISIBLE_MS)
            viewModel.consumeSaved()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.invoicing_series_title), style = MaterialTheme.typography.titleLarge)
            if (canAdd) {
                Button(onClick = { creating = true }) {
                    Text(stringResource(R.string.invoicing_series_new))
                }
            }
        }

        state.errorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        if (state.saved) {
            Text(stringResource(R.string.invoicing_series_saved))
        }
        if (state.series.isEmpty() && !state.loading) {
            Text(stringResource(R.string.invoicing_series_empty))
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.series, key = { it.id }) { serie ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${serie.serie} · ${serie.name}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.invoicing_series_timbrado) + ": " + serie.timbrado,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = stringResource(R.string.invoicing_series_number, serie.currentNumber),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = stringResource(
                                R.string.invoicing_series_validity,
                                serie.validFrom,
                                serie.validUntil,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!serie.active) {
                            Text(
                                text = stringResource(R.string.invoicing_series_inactive),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (isInvoiceSerieExpired(serie.validUntil)) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text(
                                    text = stringResource(R.string.invoicing_series_expired),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                        }
                        if (serie.isPlaceholder) {
                            Text(
                                text = stringResource(R.string.invoicing_series_placeholder),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (canChange) {
                                TextButton(onClick = { editorId = serie.id }) {
                                    Text(stringResource(R.string.invoicing_series_edit))
                                }
                            }
                            if (canDelete) {
                                TextButton(onClick = { deletingId = serie.id }) {
                                    Text(
                                        stringResource(R.string.invoicing_series_delete),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        InvoiceSerieDialog(
            existing = editing,
            errorRes = state.errorRes,
            saving = state.saving,
            onDismiss = {
                creating = false
                editorId = null
                viewModel.clearError()
            },
            onSubmit = { draft ->
                viewModel.save(existingId = editing?.id, draft = draft)
            },
        )
    }

    deleting?.let { serie ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(stringResource(R.string.invoicing_series_delete)) },
            text = { Text(stringResource(R.string.invoicing_series_delete_confirm, serie.serie)) },
            confirmButton = {
                Button(onClick = {
                    viewModel.delete(serie.id)
                    deletingId = null
                }) {
                    Text(stringResource(R.string.invoicing_series_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun InvoiceSerieDialog(
    existing: InvoiceSerieDto?,
    errorRes: Int?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (InvoiceSerieDraft) -> Unit,
) {
    var timbrado by rememberSaveable(existing?.id) { mutableStateOf(existing?.timbrado.orEmpty()) }
    var serie by rememberSaveable(existing?.id) { mutableStateOf(existing?.serie.orEmpty()) }
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var startNumber by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.startNumber?.toString() ?: "0")
    }
    var currentNumber by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.currentNumber?.toString().orEmpty())
    }
    var validFrom by rememberSaveable(existing?.id) { mutableStateOf(existing?.validFrom.orEmpty()) }
    var validUntil by rememberSaveable(existing?.id) { mutableStateOf(existing?.validUntil.orEmpty()) }
    var active by rememberSaveable(existing?.id) { mutableStateOf(existing?.active ?: true) }
    val scrollState = rememberScrollState()

    LaunchedEffect(errorRes) {
        if (errorRes != null) scrollState.animateScrollTo(scrollState.maxValue)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (existing == null) R.string.invoicing_series_new else R.string.invoicing_series_edit,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = timbrado,
                    onValueChange = { timbrado = it },
                    label = { Text(stringResource(R.string.invoicing_series_timbrado)) },
                    supportingText = { Text(stringResource(R.string.invoicing_series_timbrado_guide)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = serie,
                    onValueChange = { serie = it },
                    label = { Text(stringResource(R.string.invoicing_series_serie)) },
                    supportingText = { Text(stringResource(R.string.invoicing_series_serie_guide)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.invoicing_series_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = startNumber,
                    onValueChange = { startNumber = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.invoicing_series_start)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = currentNumber,
                    onValueChange = { currentNumber = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.invoicing_series_current)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = validFrom,
                    onValueChange = { validFrom = it },
                    label = { Text(stringResource(R.string.invoicing_series_valid_from)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = validUntil,
                    onValueChange = { validUntil = it },
                    label = { Text(stringResource(R.string.invoicing_series_valid_until)) },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.invoicing_series_active))
                    Switch(checked = active, onCheckedChange = { active = it })
                }
                if (isInvoiceSerieExpired(validUntil)) {
                    Text(
                        text = stringResource(R.string.invoicing_series_expired),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                errorRes?.let { res ->
                    Text(stringResource(res), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        InvoiceSerieDraft(
                            timbrado = timbrado,
                            serie = serie,
                            name = name,
                            startNumber = startNumber.toIntOrNull() ?: 0,
                            currentNumber = currentNumber.toIntOrNull(),
                            validFrom = validFrom,
                            validUntil = validUntil,
                            active = active,
                        ),
                    )
                },
                enabled = !saving,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
