package com.medvet.android.feature.payments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.medvet.android.data.local.UnpaidServiceEntity
import com.medvet.android.data.repository.PaymentMath

@Composable
fun UnpaidScreen(
    canCharge: Boolean,
    onCharge: (serviceIds: String, total: String, clientId: Int, clientName: String) -> Unit,
    onOpenPayment: (Int) -> Unit,
    viewModel: UnpaidViewModel = hiltViewModel(),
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
        ) {
            OutlinedTextField(
                value = state.dateFrom,
                onValueChange = viewModel::onDateFromChange,
                label = { Text(stringResource(R.string.payment_filter_from)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.dateTo,
                onValueChange = viewModel::onDateToChange,
                label = { Text(stringResource(R.string.payment_filter_to)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = viewModel::applyFilter) {
                Text(stringResource(R.string.payment_filter_apply))
            }
            state.clientName?.let { name ->
                Text(
                    text = stringResource(R.string.payment_client_filter, name),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        state.errorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        state.selectionErrorRes?.let { res ->
            Text(text = stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        if (state.services.isEmpty() && !state.loading) {
            Text(stringResource(R.string.payment_empty))
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.services, key = { it.serviceId }) { row ->
                UnpaidRow(
                    row = row,
                    selected = row.serviceId in state.selected,
                    onToggle = { viewModel.toggle(row.serviceId) },
                    onOpenPayment = onOpenPayment,
                )
            }
        }

        if (state.selectedServices.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.payment_selected_summary,
                    state.selected.size,
                    state.selectedTotal,
                ),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val clientId = state.selectedClientId ?: return@Button
                        onCharge(
                            state.selected.joinToString(","),
                            state.selectedTotal,
                            clientId,
                            state.selectedServices.firstOrNull()?.clientName.orEmpty(),
                        )
                    },
                    enabled = canCharge && state.canCharge,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.payment_charge_action))
                }
                TextButton(onClick = viewModel::clearSelection) {
                    Text(stringResource(R.string.payment_clear_selection))
                }
            }
        }
    }
}

@Composable
private fun UnpaidRow(
    row: UnpaidServiceEntity,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpenPayment: (Int) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val settled = row.paymentId != null
            Checkbox(
                checked = selected,
                onCheckedChange = if (settled) null else { { onToggle() } },
                enabled = !settled,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(serviceTypeLabelRes(row.serviceType))} · ${row.animalName}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "${row.date} · ${row.clientName}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = PaymentMath.formatMoney(PaymentMath.parseMoney(row.serviceCost)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                row.installment?.let { installment ->
                    Text(
                        text = stringResource(
                            R.string.payment_detail_installments,
                            row.paidInstallments,
                            installment,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            row.paymentId?.let { paymentId ->
                TextButton(onClick = { onOpenPayment(paymentId) }) {
                    Text(stringResource(R.string.clinical_detail_open))
                }
            }
        }
    }
}
