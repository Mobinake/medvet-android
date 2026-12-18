package com.medvet.android.feature.payments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay

/** Tiempo que el aviso de guardado queda visible antes de consumirse. */
private const val SAVED_CONFIRMATION_VISIBLE_MS = 3_000L

@Composable
fun PaymentDetailScreen(
    canChange: Boolean,
    viewModel: PaymentDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showInstallmentConfirm by rememberSaveable { mutableStateOf(false) }
    val selectedMethodName = state.methods.firstOrNull { it.id == state.selectedMethodId }?.name

    // why: consumir el aviso en el mismo frame lo borraba antes del primer dibujo; se mantiene
    // visible unos segundos y recien despues se limpia — #77
    LaunchedEffect(state.noteSaved) {
        if (state.noteSaved) {
            delay(SAVED_CONFIRMATION_VISIBLE_MS)
            viewModel.consumeNoteSaved()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.payment_detail_title), style = MaterialTheme.typography.titleLarge)

        val payment = state.payment
        if (payment == null) {
            // why: si el primer refresh falla sin cache, el error del view model es mas util que
            // "no encontrado"; el mensaje de carga solo aplica mientras `loading` — #14
            val messageRes = state.errorRes
                ?: if (state.loading) R.string.payment_detail_loading else R.string.error_not_found
            Text(stringResource(messageRes))
            return@Column
        }

        Text(
            text = payment.clientName,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(
                R.string.payment_detail_total,
                PaymentMath.formatGs(payment.total),
            ),
        )
        Text(
            stringResource(
                R.string.payment_detail_installment_value,
                PaymentMath.formatGs(payment.installmentValue),
            ),
        )
        Text(
            stringResource(
                R.string.payment_detail_installments,
                state.registeredInstallments,
                payment.installment,
            ),
        )
        Text(
            text = if (state.fullyPaid) {
                stringResource(R.string.payment_detail_fully_paid)
            } else {
                stringResource(
                    R.string.payment_detail_pending,
                    PaymentMath.formatGs(payment.pendingAmount),
                )
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (PaymentMath.parseMoney(payment.paidAmount).signum() > 0) {
            Text(
                text = stringResource(
                    R.string.payment_detail_paid,
                    PaymentMath.formatGs(payment.paidAmount),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = payment.invoiceNumber?.let {
                stringResource(R.string.payment_detail_invoice, it)
            } ?: stringResource(R.string.payment_detail_no_invoice),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(R.string.payment_detail_readonly),
            style = MaterialTheme.typography.labelSmall,
        )

        val shareBody = receiptText(
            buildList {
                add(stringResource(R.string.payment_share_title))
                add(stringResource(R.string.payment_share_client, payment.clientName))
                add(
                    payment.invoiceNumber?.let {
                        stringResource(R.string.payment_detail_invoice, it)
                    } ?: stringResource(R.string.payment_detail_no_invoice),
                )
                add(
                    stringResource(
                        R.string.payment_receipt_total,
                        PaymentMath.formatGs(payment.total),
                    ),
                )
                add(
                    stringResource(
                        R.string.payment_detail_installment_value,
                        PaymentMath.formatGs(payment.installmentValue),
                    ),
                )
                add(
                    stringResource(
                        R.string.payment_detail_installments,
                        state.registeredInstallments,
                        payment.installment,
                    ),
                )
                state.adjustments.forEach { adjustment ->
                    add("${adjustment.description}: ${PaymentMath.formatGs(adjustment.amount)}")
                }
                state.services.forEach { service ->
                    add(
                        "${stringResource(serviceTypeLabelRes(service.serviceType))} · " +
                            "${service.animalName} · ${service.date} · " +
                            PaymentMath.formatGs(service.serviceCost),
                    )
                }
                state.installments.forEach { installment ->
                    val amount = PaymentMath.parseMoney(installment.amount)
                    val amountText = if (amount.signum() > 0) {
                        " · " + stringResource(
                            R.string.payment_detail_payment_amount,
                            PaymentMath.formatGs(amount),
                        )
                    } else {
                        ""
                    }
                    val referenceText = if (installment.reference.isNotBlank()) {
                        " · " + stringResource(
                            R.string.payment_detail_reference,
                            installment.reference,
                        )
                    } else {
                        ""
                    }
                    add("${installment.date} · ${installment.paymentMethodName}$amountText$referenceText")
                }
            },
        )
        val shareSubject = stringResource(R.string.payment_share_subject)
        val chooserTitle = stringResource(R.string.payment_share_chooser)
        Button(
            onClick = {
                shareText(
                    context = context,
                    text = shareBody,
                    subject = shareSubject,
                    chooserTitle = chooserTitle,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.payment_share_action))
        }
        if (state.emailReady) {
            Button(
                onClick = { viewModel.sendReceiptByEmail(shareSubject, shareBody) },
                enabled = !state.emailSending,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (state.emailSending) R.string.email_sending else R.string.email_send_action,
                    ),
                )
            }
            if (state.emailSent) {
                Text(
                    stringResource(R.string.email_sent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            state.emailErrorRes?.let { res ->
                Text(
                    stringResource(res),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        if (state.adjustments.isNotEmpty() || payment.discountOrIncrease != null) {
            HorizontalDivider()
            Text(
                stringResource(R.string.payment_detail_adjustments),
                style = MaterialTheme.typography.titleSmall,
            )
            state.adjustments.forEach { adjustment ->
                Text(
                    text = "${adjustment.description}: " +
                        PaymentMath.formatGs(adjustment.amount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            payment.discountOrIncrease?.let { adjustment ->
                Text(
                    text = stringResource(R.string.payment_adjustment) + ": " +
                        PaymentMath.formatGs(adjustment),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        HorizontalDivider()
        Text(stringResource(R.string.payment_detail_services), style = MaterialTheme.typography.titleSmall)
        state.services.forEach { service ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "${stringResource(serviceTypeLabelRes(service.serviceType))} · ${service.animalName}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "${service.date} · ${PaymentMath.formatGs(service.serviceCost)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        HorizontalDivider()
        Text(stringResource(R.string.payment_note), style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = state.note,
            onValueChange = viewModel::onNoteChange,
            label = { Text(stringResource(R.string.payment_note)) },
            enabled = canChange,
            modifier = Modifier.fillMaxWidth(),
        )
        if (canChange) {
            Button(onClick = viewModel::saveNote, enabled = !state.saving) {
                Text(stringResource(R.string.payment_detail_save_note))
            }
        }
        if (state.noteSaved) {
            Text(stringResource(R.string.settings_saved), style = MaterialTheme.typography.bodySmall)
        }

        if (canChange && !state.fullyPaid) {
            HorizontalDivider()
            Text(stringResource(R.string.payment_method), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.methods.forEach { method ->
                    FilterChip(
                        selected = state.selectedMethodId == method.id,
                        onClick = { viewModel.selectMethod(method.id) },
                        label = { Text(method.name) },
                    )
                }
            }
            OutlinedTextField(
                value = state.registerAmount,
                onValueChange = viewModel::onRegisterAmountChange,
                label = { Text(stringResource(R.string.payment_detail_amount)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.reference,
                onValueChange = viewModel::onReferenceChange,
                label = { Text(stringResource(R.string.payment_detail_reference_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { showInstallmentConfirm = true },
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.payment_detail_register_payment))
            }
            if (showInstallmentConfirm) {
                val nextInstallment = state.registeredInstallments + 1
                val partialAmount = PaymentMath.parseAdjustment(state.registerAmount)
                AlertDialog(
                    onDismissRequest = { showInstallmentConfirm = false },
                    title = { Text(stringResource(R.string.payment_confirm_installment_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(
                                    R.string.payment_confirm_installment_number,
                                    nextInstallment,
                                    payment.installment,
                                ),
                            )
                            Text(
                                stringResource(
                                    R.string.payment_share_method,
                                    selectedMethodName ?: "—",
                                ),
                            )
                            if (partialAmount != null) {
                                Text(
                                    stringResource(
                                        R.string.payment_confirm_partial,
                                        PaymentMath.formatGs(partialAmount),
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            } else {
                                Text(
                                    stringResource(
                                        R.string.payment_installment_breakdown,
                                        nextInstallment,
                                        PaymentMath.formatGs(payment.installmentValue),
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            if (state.reference.isNotBlank()) {
                                Text(
                                    stringResource(
                                        R.string.payment_detail_reference,
                                        state.reference.trim(),
                                    ),
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showInstallmentConfirm = false
                                viewModel.registerInstallment()
                            },
                        ) {
                            Text(stringResource(R.string.payment_confirm_action))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showInstallmentConfirm = false }) {
                            Text(stringResource(R.string.payment_confirm_cancel))
                        }
                    },
                )
            }
        }

        state.errorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }

        state.installments.forEach { installment ->
            Column {
                val amount = PaymentMath.parseMoney(installment.amount)
                val amountText = if (amount.signum() > 0) {
                    " · " + stringResource(
                        R.string.payment_detail_payment_amount,
                        PaymentMath.formatGs(amount),
                    )
                } else {
                    ""
                }
                Text(
                    text = "${installment.date} · ${installment.paymentMethodName}$amountText",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (installment.reference.isNotBlank()) {
                    Text(
                        text = stringResource(
                            R.string.payment_detail_reference,
                            installment.reference,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

