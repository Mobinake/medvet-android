package com.medvet.android.feature.dashboard

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ConnectivityObserver
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.PendingSyncOpEntity
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.OnboardingTodoRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.OnboardingTodo
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.domain.navigation.NavSection
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DashboardKpi(val key: String, val value: Int)

data class DashboardQuickActions(
    val newAppointment: Boolean,
    val search: Boolean,
    val newClient: Boolean,
)

fun quickActionsFor(user: UserAccount): DashboardQuickActions = DashboardQuickActions(
    newAppointment = user.hasPermission(Permissions.APPOINTMENT_ADD),
    search = NavSection.SEARCH.isVisibleFor(user),
    newClient = user.hasPermission(Permissions.CLIENT_ADD),
)

fun kpiStatusFilter(key: String): String? =
    key.takeUnless { it == DashboardUiState.TOTAL_KEY }

fun dashboardDayRange(date: LocalDate, zone: ZoneId): Pair<Long, Long> {
    val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return start to end
}

fun formatDashboardDate(date: LocalDate, today: LocalDate, locale: Locale): String {
    val pattern = if (date.year == today.year) "dd MMM" else "dd MMM yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

data class DashboardNextItem(
    val localId: String,
    val animalName: String,
    val startAt: Long,
    val consultationTypeName: String,
    val status: String,
)

enum class DashboardTodoTarget { SETTINGS, INVOICE_SERIES, USERS }

fun dashboardTodoTarget(key: String): DashboardTodoTarget? = when (key) {
    "clinic_profile", "catalogs" -> DashboardTodoTarget.SETTINGS
    "invoice_series" -> DashboardTodoTarget.INVOICE_SERIES
    "professionals" -> DashboardTodoTarget.USERS
    else -> null
}

private fun canViewOnboardingTodos(user: UserAccount): Boolean =
    user.role == UserRole.ADMIN || user.role == UserRole.ADMINISTRACION

data class DashboardUiState(
    val date: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val counts: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val kpis: List<DashboardKpi> = emptyList(),
    val next: List<DashboardNextItem> = emptyList(),
    val pending: Int = 0,
    val conflicts: Int = 0,
    val offline: Boolean = false,
    val canView: Boolean = false,
    val canAdd: Boolean = false,
    val canChange: Boolean = false,
    val todos: List<OnboardingTodo> = emptyList(),
) {
    companion object {
        const val TOTAL_KEY = "total"
    }
}

private data class Viewer(
    val canView: Boolean = false,
    val canAdd: Boolean = false,
    val canChange: Boolean = false,
    val professionalId: Int? = null,
    val canViewTodos: Boolean = false,
)

private data class DayQuery(val date: LocalDate, val nowMillis: Long, val viewer: Viewer)

private data class DashboardSources(
    val appointments: List<AppointmentEntity>,
    val next: List<AppointmentEntity>,
    val pending: Int,
    val animalRows: List<AnimalEntity>,
    val failedOps: List<PendingSyncOpEntity>,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    private val animals: AnimalRepository,
    private val savedStateHandle: SavedStateHandle,
    // why: el instante del reloj se inyecta para que la ventana de `next` no dependa de la hora
    // real de ejecucion (el test fallaba entre las 00:00 y las 08:00) — #94
    private val clock: Clock,
    private val connectivity: ConnectivityObserver,
    private val todoRepository: OnboardingTodoRepository,
) : ViewModel() {
    private val dateEpochDay = savedStateHandle.getStateFlow(KEY_DATE, LocalDate.now(clock).toEpochDay())
    private val nowMillis = MutableStateFlow(clock.millis())
    private val viewer = MutableStateFlow(Viewer())
    private val pendingTodos = MutableStateFlow<List<OnboardingTodo>>(emptyList())
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    val uiState: StateFlow<DashboardUiState> = combine(
        dateEpochDay,
        nowMillis,
        viewer,
    ) { epochDay, now, granted -> DayQuery(LocalDate.ofEpochDay(epochDay), now, granted) }
        .flatMapLatest { query ->
            val (start, end) = dashboardDayRange(query.date, clock.zone)
            combine(
                repository.observeRange(start, end),
                repository.observeNext(query.nowMillis, nextWindow(query.viewer)),
                repository.observePendingCount(),
                animals.observe(""),
                repository.observeFailedOps(),
            ) { appointments, next, pending, animalRows, failedOps ->
                DashboardSources(appointments, next, pending, animalRows, failedOps)
            }.combine(connectivity.isOnline) { sources, online ->
                buildState(
                    query,
                    sources.appointments,
                    sources.next,
                    sources.pending,
                    sources.animalRows,
                    sources.failedOps,
                    offline = !online,
                )
            }
        }.combine(pendingTodos) { state, todos ->
            state.copy(todos = todos)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DashboardUiState())

    fun applyUser(user: UserAccount) {
        val canViewTodos = canViewOnboardingTodos(user)
        viewer.value = Viewer(
            canView = user.hasPermission(Permissions.APPOINTMENT_VIEW),
            canAdd = user.hasPermission(Permissions.APPOINTMENT_ADD),
            canChange = user.hasPermission(Permissions.APPOINTMENT_CHANGE),
            professionalId = user.id.takeIf { user.role == UserRole.VETERINARIO },
            canViewTodos = canViewTodos,
        )
        if (canViewTodos) loadTodos() else pendingTodos.value = emptyList()
    }

    fun loadTodos() {
        if (!viewer.value.canViewTodos) return
        viewModelScope.launch {
            todoRepository.load().onSuccess { items ->
                pendingTodos.value = items.filterNot { it.completed }
            }
        }
    }

    fun refresh() {
        nowMillis.value = clock.millis()
    }

    fun setDate(date: LocalDate) {
        savedStateHandle[KEY_DATE] = date.toEpochDay()
        refresh()
    }

    fun shiftDate(days: Long) {
        setDate(currentDate().plusDays(days))
    }

    fun goToday() {
        setDate(LocalDate.now(clock))
    }

    fun pullRefresh() {
        viewModelScope.launch {
            _refreshing.value = true
            try {
                repository.refresh()
                if (viewer.value.canViewTodos) {
                    todoRepository.load().onSuccess { items ->
                        pendingTodos.value = items.filterNot { it.completed }
                    }
                }
            } finally {
                _refreshing.value = false
            }
            refresh()
        }
    }

    private fun currentDate(): LocalDate =
        savedStateHandle.get<Long>(KEY_DATE)?.let(LocalDate::ofEpochDay) ?: LocalDate.now(clock)

    private fun buildState(
        query: DayQuery,
        appointments: List<AppointmentEntity>,
        next: List<AppointmentEntity>,
        pending: Int,
        animalRows: List<AnimalEntity>,
        failedOps: List<PendingSyncOpEntity>,
        offline: Boolean,
    ): DashboardUiState {
        val professionalId = query.viewer.professionalId
        val inScope = { appointment: AppointmentEntity ->
            professionalId == null || appointment.professionalId == professionalId
        }
        val scoped = appointments.filter(inScope)
        val counts = AppointmentStatus.ALL.associateWith { status ->
            scoped.count { it.status == status }
        }
        val kpis = buildList {
            if (query.viewer.canView) add(DashboardKpi(DashboardUiState.TOTAL_KEY, scoped.size))
            if (query.viewer.canChange) {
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
        val animalNames = animalRows.associate { it.localId to it.name }
        return DashboardUiState(
            date = query.date,
            today = LocalDate.now(clock),
            counts = counts,
            total = scoped.size,
            kpis = kpis,
            next = next.filter(inScope).take(NEXT_LIMIT).map { appointment ->
                DashboardNextItem(
                    localId = appointment.localId,
                    animalName = animalNames[appointment.animalLocalId].orEmpty(),
                    startAt = appointment.startAt,
                    consultationTypeName = appointment.consultationTypeName,
                    status = appointment.status,
                )
            },
            pending = pending,
            conflicts = failedOps.count { it.terminal },
            offline = offline,
            canView = query.viewer.canView,
            canAdd = query.viewer.canAdd,
            canChange = query.viewer.canChange,
        )
    }

    // why: el recorte por profesional ocurre despues del LIMIT del DAO, asi que la ventana se pide mas ancha — #42
    private fun nextWindow(viewer: Viewer): Int =
        if (viewer.professionalId == null) NEXT_LIMIT else NEXT_LIMIT * NEXT_POOL_FACTOR

    companion object {
        const val KEY_DATE = "dashboard_date"

        private const val NEXT_LIMIT = 8
        private const val NEXT_POOL_FACTOR = 3
    }
}
