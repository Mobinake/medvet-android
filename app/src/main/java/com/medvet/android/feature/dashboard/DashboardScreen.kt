package com.medvet.android.feature.dashboard

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.appointmentStatusLabel
import com.medvet.android.ui.appointmentTimeLabel

@Composable
fun DashboardScreen(
    user: UserAccount,
    onOpenAgenda: () -> Unit,
    onNewAppointment: () -> Unit,
    onOpenAppointment: (String) -> Unit = {},
    onOpenHelp: () -> Unit = {},
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val helpDescription = stringResource(R.string.help_open)

    LaunchedEffect(user) { viewModel.applyUser(user) }
    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.home_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onOpenHelp,
                modifier = Modifier.semantics { contentDescription = helpDescription },
            ) {
                Text(
                    text = "?",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Button(onClick = { viewModel.shiftDate(-1) }) {
                Text(stringResource(R.string.dashboard_previous_day))
            }
            Text(state.date.toString(), style = MaterialTheme.typography.titleMedium)
            Button(onClick = { viewModel.shiftDate(1) }) {
                Text(stringResource(R.string.dashboard_next_day))
            }
        }
        if (state.pending > 0) {
            Text(
                text = "${stringResource(R.string.sync_pending)}: ${state.pending}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        state.kpis.forEach { kpi ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(kpiLabel(kpi.key), style = MaterialTheme.typography.bodyMedium)
                    Text(kpi.value.toString(), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (state.canView) {
            Text(stringResource(R.string.dashboard_next), style = MaterialTheme.typography.titleMedium)
            if (state.next.isEmpty()) {
                Text(stringResource(R.string.dashboard_no_next), style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.next, key = { it.localId }) { appointment ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenAppointment(appointment.localId) },
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                appointment.animalName.ifBlank {
                                    stringResource(R.string.field_animal)
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                appointmentTimeLabel(appointment.startAt),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                appointment.consultationTypeName,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(appointmentStatusLabel(appointment.status)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenAgenda, enabled = state.canView) {
                Text(stringResource(R.string.nav_agenda))
            }
            if (state.canAdd) {
                Button(onClick = onNewAppointment) {
                    Text(stringResource(R.string.appointment_new))
                }
            }
        }
    }
}

@Composable
private fun kpiLabel(key: String): String = if (key == DashboardUiState.TOTAL_KEY) {
    stringResource(R.string.dashboard_total)
} else {
    stringResource(appointmentStatusLabel(key))
}
