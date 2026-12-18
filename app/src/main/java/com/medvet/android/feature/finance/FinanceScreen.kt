package com.medvet.android.feature.finance

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.core.documents.shareDocument
import com.medvet.android.core.exports.CSV_MIME_TYPE
import com.medvet.android.data.remote.dto.FinanceMonthDto
import com.medvet.android.data.remote.dto.TopDebtorDto
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.ui.RefreshableContent

@Composable
fun FinanceScreen(
    canOpenUnpaid: Boolean,
    onOpenUnpaid: (clientId: Int, clientName: String) -> Unit,
    viewModel: FinanceViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var shareUnavailable by remember { mutableStateOf(false) }

    LaunchedEffect(state.exported) {
        val file = state.exported ?: return@LaunchedEffect
        shareUnavailable = !shareDocument(context, file, CSV_MIME_TYPE, subject = file.name)
        viewModel.consumeExport()
    }

    FinanceContent(
        state = state,
        shareUnavailable = shareUnavailable,
        canOpenUnpaid = canOpenUnpaid,
        onPreviousYear = viewModel::previousYear,
        onNextYear = viewModel::nextYear,
        onPreviousMonth = viewModel::previousMonth,
        onNextMonth = viewModel::nextMonth,
        onSelectMonth = viewModel::selectMonth,
        onRefresh = viewModel::refresh,
        onExport = viewModel::export,
        onOpenUnpaid = onOpenUnpaid,
    )
}

@Composable
private fun FinanceContent(
    state: FinanceUiState,
    shareUnavailable: Boolean,
    canOpenUnpaid: Boolean,
    onPreviousYear: () -> Unit,
    onNextYear: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectMonth: (Int) -> Unit,
    onRefresh: () -> Unit,
    onExport: (FinanceReport) -> Unit,
    onOpenUnpaid: (clientId: Int, clientName: String) -> Unit,
) {
    RefreshableContent(
        refreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "year_selector") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = onPreviousYear, enabled = state.canPreviousYear) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.finance_previous_year),
                        )
                    }
                    Text(
                        text = stringResource(R.string.finance_year, state.year),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton(onClick = onNextYear, enabled = state.canNextYear) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.finance_next_year),
                        )
                    }
                }
            }
            state.errorRes?.let { res ->
                item(key = "error") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(res),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRefresh) {
                            Text(stringResource(R.string.finance_retry))
                        }
                    }
                }
            }
            if (state.loading) {
                item(key = "loading") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.finance_loading))
                    }
                }
            }
            item(key = "activity") {
                ActivitySection(state = state, onSelectMonth = onSelectMonth)
            }
            item(key = "summary") {
                SummarySection(
                    state = state,
                    canOpenUnpaid = canOpenUnpaid,
                    onPreviousMonth = onPreviousMonth,
                    onNextMonth = onNextMonth,
                    onOpenUnpaid = onOpenUnpaid,
                )
            }
            item(key = "export") {
                ExportSection(
                    state = state,
                    shareUnavailable = shareUnavailable,
                    onExport = onExport,
                )
            }
        }
    }
}

@Composable
private fun ActivitySection(
    state: FinanceUiState,
    onSelectMonth: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.finance_activity_title),
            style = MaterialTheme.typography.titleMedium,
        )
        if (state.months.isEmpty() && !state.loading) {
            Text(
                text = stringResource(R.string.finance_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        state.months.forEach { month ->
            MonthRow(
                month = month,
                selected = month.month == state.month,
                onSelect = { onSelectMonth(month.month) },
            )
        }
    }
}

@Composable
private fun MonthRow(
    month: FinanceMonthDto,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(financeMonthLabelRes(month.month)),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.finance_services_count_value, month.servicesCount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = stringResource(
                    R.string.finance_billed_value,
                    PaymentMath.formatGs(month.billed),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(
                    R.string.finance_collected_pending_value,
                    PaymentMath.formatGs(month.collected),
                    PaymentMath.formatGs(month.pending),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SummarySection(
    state: FinanceUiState,
    canOpenUnpaid: Boolean,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onOpenUnpaid: (clientId: Int, clientName: String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPreviousMonth, enabled = state.canPreviousMonth) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.finance_previous_month),
                )
            }
            Text(
                text = stringResource(
                    R.string.finance_summary_title,
                    stringResource(financeMonthLabelRes(state.month)),
                    state.year,
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onNextMonth, enabled = state.canNextMonth) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.finance_next_month),
                )
            }
        }
        val summary = state.summary ?: return@Column
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.finance_billed_value,
                        PaymentMath.formatGs(summary.billed),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(
                        R.string.finance_collected_value,
                        PaymentMath.formatGs(summary.collected),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(
                        R.string.finance_pending_value,
                        PaymentMath.formatGs(summary.pending),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.finance_services_count_value, summary.servicesCount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(
            text = stringResource(R.string.finance_top_debtors_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (summary.topDebtors.isEmpty()) {
            Text(
                text = stringResource(R.string.finance_no_debtors),
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            summary.topDebtors.forEach { debtor ->
                DebtorRow(
                    debtor = debtor,
                    canOpenUnpaid = canOpenUnpaid,
                    onOpenUnpaid = onOpenUnpaid,
                )
            }
        }
    }
}

@Composable
private fun DebtorRow(
    debtor: TopDebtorDto,
    canOpenUnpaid: Boolean,
    onOpenUnpaid: (clientId: Int, clientName: String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = debtor.clientName,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = PaymentMath.formatGs(debtor.totalDebt),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.finance_debtor_days, debtor.daysOwed) +
                        " · " + stringResource(R.string.finance_debtor_unpaid, debtor.unpaidCount),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.finance_debtor_oldest, debtor.oldestDate),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (canOpenUnpaid) {
                TextButton(onClick = { onOpenUnpaid(debtor.clientId, debtor.clientName) }) {
                    Text(stringResource(R.string.finance_open_unpaid))
                }
            }
        }
    }
}

@Composable
private fun ExportSection(
    state: FinanceUiState,
    shareUnavailable: Boolean,
    onExport: (FinanceReport) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(
            text = stringResource(R.string.finance_export_title),
            style = MaterialTheme.typography.titleMedium,
        )
        ExportButton(
            labelRes = R.string.finance_export_income,
            enabled = !state.exporting,
            onClick = { onExport(FinanceReport.INCOME) },
        )
        ExportButton(
            labelRes = R.string.finance_export_payment_methods,
            enabled = !state.exporting,
            onClick = { onExport(FinanceReport.PAYMENT_METHODS) },
        )
        ExportButton(
            labelRes = R.string.finance_export_debtors,
            enabled = !state.exporting,
            onClick = { onExport(FinanceReport.DEBTORS) },
        )
        if (state.exporting) {
            Text(
                text = stringResource(R.string.finance_export_working),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        state.exportErrorRes?.let { res ->
            Text(
                text = stringResource(res),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (shareUnavailable) {
            Text(
                text = stringResource(R.string.finance_export_share_unavailable),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ExportButton(
    @StringRes labelRes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(labelRes))
    }
}
