package com.medvet.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.domain.model.EmailLog

@Composable
fun EmailHistoryScreen(
    viewModel: EmailHistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.email_history_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmailFilterChip(
                label = R.string.email_history_filter_all,
                selected = state.statusFilter == null,
                onClick = { viewModel.setStatusFilter(null) },
            )
            EmailFilterChip(
                label = R.string.email_history_filter_sent,
                selected = state.statusFilter == EmailLog.STATUS_SENT,
                onClick = { viewModel.setStatusFilter(EmailLog.STATUS_SENT) },
            )
            EmailFilterChip(
                label = R.string.email_history_filter_failed,
                selected = state.statusFilter == EmailLog.STATUS_FAILED,
                onClick = { viewModel.setStatusFilter(EmailLog.STATUS_FAILED) },
            )
        }
        state.errorRes?.let { res ->
            Text(stringResource(res), color = MaterialTheme.colorScheme.error)
        }
        if (state.loading) {
            Text(
                stringResource(R.string.email_history_loading),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.loaded && state.items.isEmpty() && !state.loading) {
            Text(stringResource(R.string.email_history_empty))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.items, key = { it.id }) { log ->
                EmailLogCard(log)
            }
        }
    }
}

@Composable
private fun EmailFilterChip(label: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(stringResource(label)) },
    )
}

@Composable
private fun EmailLogCard(log: EmailLog) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(log.subject.ifBlank { log.toEmail }, style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.email_history_to, log.toEmail),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(emailKindLabel(log.kind)) + " · " +
                    stringResource(emailStatusLabel(log.status)),
                style = MaterialTheme.typography.labelMedium,
                color = if (log.isSent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
            val date = log.sentAt ?: log.createdAt
            if (date.isNotBlank()) {
                Text(
                    text = stringResource(R.string.email_history_date, date),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            log.attachmentName?.takeIf { it.isNotBlank() }?.let { name ->
                Text(
                    text = stringResource(R.string.email_history_attachment, name),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            log.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
