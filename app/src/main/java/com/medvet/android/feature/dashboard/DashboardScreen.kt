package com.medvet.android.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.OnboardingTodo
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.RefreshableContent
import com.medvet.android.ui.appointmentStatusLabel
import com.medvet.android.ui.appointmentTimeLabel
import com.medvet.android.ui.theme.MedVetPreviews
import com.medvet.android.ui.theme.MedVetTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    user: UserAccount,
    onOpenAgenda: (status: String?, date: String) -> Unit,
    onNewAppointment: () -> Unit,
    onOpenSearch: () -> Unit = {},
    onNewClient: () -> Unit = {},
    onOpenAppointment: (String) -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onOpenSyncStatus: () -> Unit = {},
    onOpenTodo: (String) -> Unit = {},
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val helpDescription = stringResource(R.string.help_open)
    val locale = LocalConfiguration.current.locales[0]
    val actions = remember(user) { quickActionsFor(user) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(user) { viewModel.applyUser(user) }
    LaunchedEffect(Unit) { viewModel.refresh() }

    RefreshableContent(
        refreshing = refreshing,
        onRefresh = viewModel::pullRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.home_title),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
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
            }
            if (!state.canView) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.dashboard_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.dashboard_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            QuickActions(
                                actions = actions,
                                onNewAppointment = onNewAppointment,
                                onOpenSearch = onOpenSearch,
                                onNewClient = onNewClient,
                            )
                        }
                    }
                }
            } else {
                item {
                    DateSelectorBar(
                        date = state.date,
                        today = state.today,
                        locale = locale,
                        onPrevious = { viewModel.shiftDate(-1) },
                        onNext = { viewModel.shiftDate(1) },
                        onToday = viewModel::goToday,
                        onOpenPicker = { showDatePicker = true },
                    )
                }
                if (state.offline) {
                    item {
                        Text(
                            text = stringResource(R.string.dashboard_offline_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                if (state.todos.isNotEmpty()) {
                    item {
                        OnboardingChecklistCard(todos = state.todos, onOpenTodo = onOpenTodo)
                    }
                }
                if (state.pending > 0 || state.conflicts > 0) {
                    item {
                        val summaryLabel = stringResource(R.string.sync_sheet_title)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = summaryLabel }
                                .clickable(onClickLabel = summaryLabel) { onOpenSyncStatus() },
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                if (state.pending > 0) {
                                    Text(
                                        text = "${stringResource(R.string.sync_pending)}: ${state.pending}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                                if (state.conflicts > 0) {
                                    Text(
                                        text = "${stringResource(R.string.sync_conflict)}: ${state.conflicts}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    KpiGrid(
                        kpis = state.kpis,
                        onOpen = { key ->
                            onOpenAgenda(kpiStatusFilter(key), state.date.toString())
                        },
                    )
                }
                item {
                    QuickActions(
                        actions = actions,
                        onNewAppointment = onNewAppointment,
                        onOpenSearch = onOpenSearch,
                        onNewClient = onNewClient,
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.dashboard_next),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (state.next.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.dashboard_no_next),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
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
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = state.date
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            viewModel.setDate(
                                Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate(),
                            )
                        }
                        showDatePicker = false
                    },
                ) {
                    Text(stringResource(R.string.appointment_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        ) {
            DatePicker(
                state = pickerState,
                title = {
                    Text(
                        text = stringResource(R.string.dashboard_pick_date),
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun DateSelectorBar(
    date: LocalDate,
    today: LocalDate,
    locale: Locale,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    onOpenPicker: () -> Unit,
) {
    val previousDescription = stringResource(R.string.dashboard_previous_day)
    val nextDescription = stringResource(R.string.dashboard_next_day)
    val formattedDate = formatDashboardDate(date, today, locale)
    val centerLabel = if (date == today) {
        "${stringResource(R.string.dashboard_today)} · $formattedDate"
    } else {
        formattedDate
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            onClick = onPrevious,
            modifier = Modifier.semantics { contentDescription = previousDescription },
        ) {
            Text(
                text = "‹",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        TextButton(
            onClick = onOpenPicker,
            modifier = Modifier.weight(1f),
        ) {
            Text(text = centerLabel, style = MaterialTheme.typography.titleMedium)
        }
        IconButton(
            onClick = onNext,
            modifier = Modifier.semantics { contentDescription = nextDescription },
        ) {
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        TextButton(
            onClick = onToday,
            enabled = date != today,
        ) {
            Text(stringResource(R.string.dashboard_today))
        }
    }
}

@Composable
private fun KpiGrid(
    kpis: List<DashboardKpi>,
    onOpen: (String) -> Unit,
) {
    val hero = kpis.firstOrNull { it.key == DashboardUiState.TOTAL_KEY }
    val statusKpis = kpis.filterNot { it.key == DashboardUiState.TOTAL_KEY }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hero != null) {
            val label = kpiLabel(hero.key)
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        onClickLabel = stringResource(R.string.dashboard_kpi_open, label),
                    ) { onOpen(hero.key) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = hero.value.toString(),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
            }
        }
        statusKpis.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { kpi ->
                    val label = kpiLabel(kpi.key)
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(
                                onClickLabel = stringResource(R.string.dashboard_kpi_open, label),
                            ) { onOpen(kpi.key) },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = kpi.value.toString(),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                            )
                        }
                    }
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@MedVetPreviews
@Composable
private fun KpiGridPreview() {
    MedVetTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                KpiGrid(
                    kpis = listOf(
                        DashboardKpi(DashboardUiState.TOTAL_KEY, 12),
                        DashboardKpi(AppointmentStatus.PENDING, 3),
                        DashboardKpi(AppointmentStatus.CONFIRMED, 4),
                        DashboardKpi(AppointmentStatus.IN_CONSULTATION, 2),
                        DashboardKpi(AppointmentStatus.ATTENDED, 3),
                    ),
                    onOpen = {},
                )
            }
        }
    }
}

@Composable
private fun QuickActions(
    actions: DashboardQuickActions,
    onNewAppointment: () -> Unit,
    onOpenSearch: () -> Unit,
    onNewClient: () -> Unit,
) {
    if (!actions.newAppointment && !actions.search && !actions.newClient) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.dashboard_quick_actions),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (actions.newAppointment) {
                OutlinedButton(onClick = onNewAppointment) {
                    Text(stringResource(R.string.appointment_new))
                }
            }
            if (actions.search) {
                OutlinedButton(onClick = onOpenSearch) {
                    Text(stringResource(R.string.nav_search))
                }
            }
            if (actions.newClient) {
                OutlinedButton(onClick = onNewClient) {
                    Text(stringResource(R.string.client_new))
                }
            }
        }
    }
}

@Composable
private fun OnboardingChecklistCard(
    todos: List<OnboardingTodo>,
    onOpenTodo: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.dashboard_todos_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.dashboard_todos_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            todos.forEach { todo ->
                val openLabel = stringResource(R.string.dashboard_todos_open, todo.label)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = openLabel) { onOpenTodo(todo.key) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "• ${todo.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (todo.optional) {
                        Text(
                            text = stringResource(R.string.dashboard_todos_optional),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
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
