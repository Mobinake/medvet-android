package com.medvet.android.feature.payments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.repository.PaymentMath

@Composable
fun ChargeScreen(
    canAddMethod: Boolean,
    onClose: () -> Unit,
    onOpenPayment: (Int) -> Unit,
    viewModel: ChargeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.payment_charge_title), style = MaterialTheme.typography.titleLarge)
        if (state.clientName.isNotBlank()) {
            Text(
                text = stringResource(R.string.payment_client_filter, state.clientName),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = stringResource(R.string.payment_total, state.total),
            style = MaterialTheme.typography.titleMedium,
        )

        Text(stringResource(R.string.payment_installments), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaymentMath.INSTALLMENTS.forEach { option ->
                FilterChip(
                    selected = state.installment == option,
                    onClick = { viewModel.setInstallment(option) },
                    label = { Text(stringResource(R.string.payment_installment_option, option)) },
                )
            }
        }
        state.installmentValues.forEachIndexed { index, value ->
            Text(
                text = stringResource(R.string.payment_installment_breakdown, index + 1, value),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        OutlinedTextField(
            value = state.adjustment,
            onValueChange = viewModel::onAdjustmentChange,
            label = { Text(stringResource(R.string.payment_adjustment)) },
            singleLine = true,
            isError = state.adjustmentErrorRes != null,
            modifier = Modifier.fillMaxWidth(),
        )
        state.adjustmentErrorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        Text(
            text = stringResource(R.string.payment_total_final, state.totalFinal),
            style = MaterialTheme.typography.titleMedium,
        )

        HorizontalDivider()
        Text(stringResource(R.string.payment_method), style = MaterialTheme.typography.titleSmall)
        if (state.methods.isEmpty() && !state.loadingMethods) {
            Text(stringResource(R.string.payment_methods_empty), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.methods.forEach { method ->
                FilterChip(
                    selected = state.selectedMethodId == method.id,
                    onClick = { viewModel.selectMethod(method.id) },
                    label = { Text(method.name) },
                )
            }
        }
        if (canAddMethod) {
            NewMethodSection(onCreate = viewModel::createMethod)
        }

        OutlinedTextField(
            value = state.note,
            onValueChange = viewModel::onNoteChange,
            label = { Text(stringResource(R.string.payment_note)) },
            modifier = Modifier.fillMaxWidth(),
        )

        state.errorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }

        Button(
            onClick = viewModel::confirm,
            enabled = !state.submitting && state.receipt == null && state.serviceIds.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (state.submitting) R.string.payment_submitting else R.string.payment_confirm,
                ),
            )
        }
    }

    state.receipt?.let { receipt ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.payment_receipt_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (receipt.invoiceNumber != null) {
                        Text(stringResource(R.string.payment_receipt_invoice, receipt.invoiceNumber))
                    } else if (receipt.pendingTimbrado) {
                        Text(stringResource(R.string.payment_receipt_pending_timbrado))
                    }
                    Text(stringResource(R.string.payment_receipt_total, receipt.total))
                    Text(stringResource(R.string.payment_receipt_installments, receipt.installment))
                }
            },
            confirmButton = {
                TextButton(onClick = { onOpenPayment(receipt.paymentId) }) {
                    Text(stringResource(R.string.clinical_detail_open))
                }
            },
            dismissButton = {
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.payment_receipt_close))
                }
            },
        )
    }
}

@Composable
private fun NewMethodSection(onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.payment_method_name)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = {
                onCreate(name)
                name = ""
            },
            enabled = name.isNotBlank(),
        ) {
            Text(stringResource(R.string.payment_method_add))
        }
    }
}
