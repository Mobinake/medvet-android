package com.medvet.android.feature.dashboard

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.appointmentStatusLabel
import com.medvet.android.ui.appointmentTimeLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

data class DashboardKpi(val key: String, val value: Int)

data class DashboardUiState(
    val date: LocalDate = LocalDate.now(),
    val counts: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val kpis: List<DashboardKpi> = emptyList(),
    val next: List<AppointmentEntity> = emptyList(),
    val pending: Int = 0,
    val canView: Boolean = false,
    val canAdd: Boolean = false,
    val canChange: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val dateEpochDay = savedStateHandle.getStateFlow(KEY_DATE, LocalDate.now().toEpochDay())
    private val permissions = MutableStateFlow(Triple(false, false, false))

    val uiState: StateFlow<DashboardUiState> = combine(
        dateEpochDay.flatMapLatest { epochDay ->
            val date = LocalDate.ofEpochDay(epochDay)
            val start = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            combine(
                repository.observeRange(start, end),
                repository.observeNext(System.currentTimeMillis(), 8),
                repository.observePendingCount(),
            ) { appointments, next, pending ->
                Triple(appointments, next, pending)
            }
        },
        permissions,
    ) { data, granted -> buildState(data.first, data.second, data.third, granted) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DashboardUiState())

    fun applyPermissions(canView: Boolean, canAdd: Boolean, canChange: Boolean) {
        permissions.value = Triple(canView, canAdd, canChange)
    }

    fun setDate(date: LocalDate) {
        savedStateHandle[KEY_DATE] = date.toEpochDay()
    }

    fun shiftDate(days: Long) {
        setDate(uiState.value.date.plusDays(days))
    }

    private fun buildState(
        appointments: List<AppointmentEntity>,
        next: List<AppointmentEntity>,
        pending: Int,
        granted: Triple<Boolean, Boolean, Boolean>,
    ): DashboardUiState {
        val date = LocalDate.ofEpochDay(dateEpochDay.value)
        val counts = AppointmentStatus.ALL.associateWith { status ->
            appointments.count { it.status == status }
        }
        val total = counts.values.sum()
        val kpis = buildList {
            if (granted.first) add(DashboardKpi("total", total))
            if (granted.third) {
                add(DashboardKpi(AppointmentStatus.PENDING, counts.getValue(AppointmentStatus.PENDING)))
                add(DashboardKpi(AppointmentStatus.CONFIRMED, counts.getValue(AppointmentStatus.CONFIRMED)))
                add(
                    DashboardKpi(
                        AppointmentStatus.IN_CONSULTATION,
                        counts.getValue(AppointmentStatus.IN_CONSULTATION),
                    ),
                )
                add(DashboardKpi(AppointmentStatus.ATTENDED, counts.getValue(AppointmentStatus.ATTENDED)))
            }
        }
        return DashboardUiState(
            date = date,
            counts = counts,
            total = total,
            kpis = kpis,
            next = next.take(8),
            pending = pending,
            canView = granted.first,
            canAdd = granted.second,
            canChange = granted.third,
        )
    }

    companion object {
        const val KEY_DATE = "dashboard_date"
    }
}

@Composable
fun DashboardScreen(
    user: UserAccount,
    onOpenAgenda: () -> Unit,
    onNewAppointment: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(user) {
        viewModel.applyPermissions(
            canView = user.hasPermission(Permissions.APPOINTMENT_VIEW),
            canAdd = user.hasPermission(Permissions.APPOINTMENT_ADD),
            canChange = user.hasPermission(Permissions.APPOINTMENT_CHANGE),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineSmall)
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
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.next, key = { it.localId }) { appointment ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(appointmentTimeLabel(appointment.startAt))
                            Text(appointment.consultationTypeName, style = MaterialTheme.typography.bodyMedium)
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
private fun kpiLabel(key: String): String = if (key == "total") {
    stringResource(R.string.dashboard_total)
} else {
    stringResource(appointmentStatusLabel(key))
}
