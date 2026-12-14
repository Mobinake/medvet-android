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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
        Text(stringResource(R.string.payment_detail_total, payment.total))
        Text(stringResource(R.string.payment_detail_installment_value, payment.installmentValue))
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
                stringResource(R.string.payment_detail_remaining, state.remaining)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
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
                        text = "${service.date} · ${service.serviceCost}",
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
            Button(
                onClick = viewModel::registerInstallment,
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.payment_detail_register_installment))
            }
        }

        state.errorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }

        state.installments.forEach { installment ->
            Text(
                text = "${installment.date} · ${installment.paymentMethodName}",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        payment.discountOrIncrease?.let { adjustment ->
            Text(
                text = stringResource(R.string.payment_adjustment) + ": " +
                    PaymentMath.formatMoney(PaymentMath.parseMoney(adjustment)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
