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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.repository.PaymentMath

@Composable
fun ChargeScreen(
    canAddMethod: Boolean,
    canCharge: Boolean = true,
    onClose: () -> Unit,
    onOpenPayment: (Int) -> Unit,
    viewModel: ChargeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isOnline = rememberIsOnline()
    val context = LocalContext.current
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    val selectedMethodName = state.methods.firstOrNull { it.id == state.selectedMethodId }?.name

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.payment_charge_title), style = MaterialTheme.typography.titleLarge)
        if (!isOnline) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Text(
                    text = stringResource(R.string.payment_offline_banner),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        if (!canCharge) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Text(
                    text = stringResource(R.string.payment_rbac_no_charge),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        if (state.clientName.isNotBlank()) {
            Text(
                text = stringResource(R.string.payment_client_filter, state.clientName),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = stringResource(R.string.payment_total, PaymentMath.formatGs(state.total)),
            style = MaterialTheme.typography.titleMedium,
        )

        Text(stringResource(R.string.payment_installments), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !state.useFreeAmount,
                onClick = { viewModel.setFreeAmountMode(false) },
                label = { Text(stringResource(R.string.payment_fixed_installments)) },
            )
            FilterChip(
                selected = state.useFreeAmount,
                onClick = { viewModel.setFreeAmountMode(true) },
                label = { Text(stringResource(R.string.payment_partial_toggle)) },
            )
        }
        if (state.useFreeAmount) {
            OutlinedTextField(
                value = state.freeAmount,
                onValueChange = viewModel::onFreeAmountChange,
                label = { Text(stringResource(R.string.payment_partial_amount)) },
                singleLine = true,
                isError = state.freeAmountErrorRes != null,
                modifier = Modifier.fillMaxWidth(),
            )
            state.freeAmountErrorRes?.let { res ->
                Text(stringResource(res), color = MaterialTheme.colorScheme.error)
            }
        } else {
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
                    text = stringResource(
                        R.string.payment_installment_breakdown,
                        index + 1,
                        PaymentMath.formatGs(value),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Text(
            stringResource(R.string.payment_adjustments_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (state.adjustment.isNotBlank()) {
            OutlinedTextField(
                value = state.adjustment,
                onValueChange = viewModel::onAdjustmentChange,
                label = { Text(stringResource(R.string.payment_adjustment)) },
                singleLine = true,
                isError = state.adjustmentErrorRes != null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        state.adjustments.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = row.description,
                    onValueChange = { viewModel.onAdjustmentDescriptionChange(row.key, it) },
                    label = { Text(stringResource(R.string.payment_adjustment_description)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = row.amount,
                        onValueChange = { viewModel.onAdjustmentAmountChange(row.key, it) },
                        label = { Text(stringResource(R.string.payment_adjustment_amount)) },
                        singleLine = true,
                        isError = state.adjustmentErrorRes != null,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.removeAdjustment(row.key) }) {
                        Text(stringResource(R.string.payment_adjustment_remove))
                    }
                }
            }
        }
        TextButton(onClick = viewModel::addAdjustment) {
            Text(stringResource(R.string.payment_adjustment_add))
        }
        state.adjustmentErrorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        Text(
            text = stringResource(
                R.string.payment_total_final,
                PaymentMath.formatGs(state.totalFinal),
            ),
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
            value = state.reference,
            onValueChange = viewModel::onReferenceChange,
            label = { Text(stringResource(R.string.payment_reference)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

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
            onClick = { showConfirm = true },
            enabled = !state.submitting && state.receipt == null &&
                state.serviceIds.isNotEmpty() && canCharge,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (state.submitting) R.string.payment_submitting else R.string.payment_confirm,
                ),
            )
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(stringResource(R.string.payment_confirm_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.clientName.isNotBlank()) {
                        Text(stringResource(R.string.payment_share_client, state.clientName))
                    }
                    Text(
                        stringResource(R.string.payment_confirm_services, state.serviceIds.size),
                    )
                    if (state.useFreeAmount) {
                        Text(
                            stringResource(
                                R.string.payment_confirm_partial,
                                PaymentMath.formatGs(state.freeAmount),
                            ),
                        )
                    } else {
                        Text(stringResource(R.string.payment_receipt_installments, state.installment))
                    }
                    Text(
                        stringResource(
                            R.string.payment_share_method,
                            selectedMethodName ?: "—",
                        ),
                    )
                    if (state.reference.isNotBlank()) {
                        Text(
                            stringResource(
                                R.string.payment_receipt_reference,
                                state.reference.trim(),
                            ),
                        )
                    }
                    Text(
                        stringResource(
                            R.string.payment_total_final,
                            PaymentMath.formatGs(state.totalFinal),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        viewModel.confirm()
                    },
                ) {
                    Text(stringResource(R.string.payment_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(stringResource(R.string.payment_confirm_cancel))
                }
            },
        )
    }

    state.receipt?.let { receipt ->
        val shareBody = receiptText(
            listOf(
                stringResource(R.string.payment_share_title),
                if (state.clientName.isNotBlank()) {
                    stringResource(R.string.payment_share_client, state.clientName)
                } else {
                    ""
                },
                selectedMethodName?.let {
                    stringResource(R.string.payment_share_method, it)
                }.orEmpty(),
                stringResource(
                    R.string.payment_receipt_total,
                    PaymentMath.formatGs(receipt.total),
                ),
                stringResource(R.string.payment_receipt_installments, receipt.installment),
                if (state.reference.isNotBlank()) {
                    stringResource(R.string.payment_receipt_reference, state.reference.trim())
                } else {
                    ""
                },
                when {
                    receipt.invoiceNumber != null ->
                        stringResource(R.string.payment_receipt_invoice, receipt.invoiceNumber)
                    receipt.pendingTimbrado ->
                        stringResource(R.string.payment_receipt_pending_timbrado)
                    else -> ""
                },
            ),
        )
        val shareSubject = stringResource(R.string.payment_share_subject)
        val chooserTitle = stringResource(R.string.payment_share_chooser)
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
                    Text(
                        stringResource(
                            R.string.payment_receipt_total,
                            PaymentMath.formatGs(receipt.total),
                        ),
                    )
                    Text(stringResource(R.string.payment_receipt_installments, receipt.installment))
                    if (state.reference.isNotBlank()) {
                        Text(
                            stringResource(
                                R.string.payment_receipt_reference,
                                state.reference.trim(),
                            ),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        shareText(
                            context = context,
                            text = shareBody,
                            subject = shareSubject,
                            chooserTitle = chooserTitle,
                        )
                    },
                ) {
                    Text(stringResource(R.string.payment_share_action))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { onOpenPayment(receipt.paymentId) }) {
                        Text(stringResource(R.string.clinical_detail_open))
                    }
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.payment_receipt_close))
                    }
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
