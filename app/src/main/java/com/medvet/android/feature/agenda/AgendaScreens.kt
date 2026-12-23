package com.medvet.android.feature.agenda

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.core.datastore.AgendaPreferencesStorage
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.core.sync.SyncWindow
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentDraft
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.data.repository.UsersRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.feature.clients.syncLabel
import com.medvet.android.ui.DateField
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.RefreshableContent
import com.medvet.android.ui.Selector
import com.medvet.android.ui.TimeField
import com.medvet.android.ui.addMinutesToTime
import com.medvet.android.ui.appointmentStatusLabel
import com.medvet.android.ui.appointmentTimeLabel
import com.medvet.android.ui.appointmentTimeRangeLabel
import com.medvet.android.ui.messageRes
import com.medvet.android.ui.messageText
import com.medvet.android.ui.theme.MedVetPreviews
import com.medvet.android.ui.theme.MedVetTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AgendaView(val wire: String) {
    DAY("day"),
    WEEK("week"),
    ;

    companion object {
        fun fromWire(value: String): AgendaView = entries.firstOrNull { it.wire == value } ?: DAY
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

private val TERMINAL_STATUSES = setOf(
    AppointmentStatus.ATTENDED,
    AppointmentStatus.CANCELLED,
    AppointmentStatus.NO_SHOW,
)

@StringRes
private fun failureTitle(failure: ApiFailure): Int = when (failure) {
    is ApiFailure.Conflict -> R.string.appointment_overlap
    else -> failure.messageRes()
}

internal fun agendaWeekRange(date: LocalDate): Pair<LocalDate, LocalDate> {
    val start = date.with(DayOfWeek.MONDAY)
    return start to start.plusDays(6L)
}

internal fun agendaRange(date: LocalDate, view: AgendaView): Pair<Long, Long> {
    val (start, endExclusive) = if (view == AgendaView.WEEK) {
        val (monday, sunday) = agendaWeekRange(date)
        monday to sunday.plusDays(1L)
    } else {
        date to date.plusDays(1L)
    }
    return start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() to
        endExclusive.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

data class AgendaDayGroup(
    val date: LocalDate,
    val items: List<AppointmentEntity>,
)

internal fun groupAgendaByDay(
    items: List<AppointmentEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<AgendaDayGroup> = items
    .sortedBy { it.startAt }
    .groupBy { Instant.ofEpochMilli(it.startAt).atZone(zone).toLocalDate() }
    .map { (date, dayItems) -> AgendaDayGroup(date, dayItems) }
    .sortedBy { it.date }

data class AgendaUiState(
    val date: LocalDate = LocalDate.now(),
    val view: AgendaView = AgendaView.DAY,
    val statusFilter: String = "",
    val items: List<AppointmentEntity> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val syncErrors: Map<String, String> = emptyMap(),
    val animalNamesByLocalId: Map<String, String> = emptyMap(),
    val ownerNamesByAnimalLocalId: Map<String, String> = emptyMap(),
    val dayGroups: List<AgendaDayGroup> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AgendaViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    private val preferences: AgendaPreferencesStorage,
    private val savedStateHandle: SavedStateHandle,
    private val window: SyncWindow = SyncWindow(),
    private val clock: Clock = Clock.systemDefaultZone(),
    animals: AnimalRepository? = null,
    clients: ClientRepository? = null,
) : ViewModel() {
    private val defaultEpochDay = LocalDate.now(clock).toEpochDay()
    private val viewWire = savedStateHandle.getStateFlow(KEY_VIEW, AgendaView.DAY.wire)
    private val dateEpochDay = savedStateHandle.getStateFlow(KEY_DATE, defaultEpochDay)
    private val statusFilter = savedStateHandle.getStateFlow(KEY_STATUS, "")
    private var userSelected = false
    private val animalFlow = animals?.observe("") ?: flowOf(emptyList())
    private val clientFlow = clients?.observeAll() ?: flowOf(emptyList())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    val uiState: StateFlow<AgendaUiState> = combine(viewWire, dateEpochDay, statusFilter) { view, date, status ->
        Triple(AgendaView.fromWire(view), LocalDate.ofEpochDay(date), status)
    }.flatMapLatest { (view, date, status) ->
        // why: el pull de citas sigue la semana que el usuario esta mirando, no la de hoy — #48
        window.setVisibleDate(date)
        val (start, end) = agendaRange(date, view)
        combine(
            repository.observeRange(start, end),
            repository.observeFailedOps(),
            animalFlow,
            clientFlow,
        ) { items, failed, animals, clients -> Quad(items, failed, animals, clients) }
            .map { (items, failed, animals, clients) ->
                val filtered = if (status.isBlank()) items else items.filter { it.status == status }
                val clientNames = clients.associate { it.localId to it.name }
                AgendaUiState(
                    date = date,
                    view = view,
                    statusFilter = status,
                    items = filtered,
                    counts = AppointmentStatus.ALL.associateWith { state ->
                        items.count { it.status == state }
                    },
                    syncErrors = failed.mapNotNull { op ->
                        op.lastError?.let { message -> op.entityLocalId to message }
                    }.toMap(),
                    animalNamesByLocalId = animals.associate { it.localId to it.name },
                    ownerNamesByAnimalLocalId = animals.associate { animal ->
                        animal.localId to clientNames[animal.ownerLocalId].orEmpty()
                    },
                    dayGroups = groupAgendaByDay(filtered),
                )
            }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AgendaUiState())

    init {
        viewModelScope.launch {
            val stored = preferences.read()
            // why: la lectura de DataStore no debe pisar una seleccion ya hecha por el usuario — #42
            if (userSelected) return@launch
            if (viewWire.value == AgendaView.DAY.wire && stored.view != AgendaView.DAY.wire) {
                savedStateHandle[KEY_VIEW] = AgendaView.fromWire(stored.view).wire
            }
            if (dateEpochDay.value == defaultEpochDay && stored.dateEpochDay != 0L) {
                savedStateHandle[KEY_DATE] = stored.dateEpochDay
            }
        }
    }

    fun setView(view: AgendaView) {
        userSelected = true
        savedStateHandle[KEY_VIEW] = view.wire
        persistPreferences()
    }

    fun setDate(date: LocalDate) {
        userSelected = true
        savedStateHandle[KEY_DATE] = date.toEpochDay()
        persistPreferences()
    }

    fun shift(days: Long) {
        val view = AgendaView.fromWire(
            savedStateHandle.get<String>(KEY_VIEW) ?: AgendaView.DAY.wire,
        )
        val date = savedStateHandle.get<Long>(KEY_DATE)?.let(LocalDate::ofEpochDay)
            ?: LocalDate.now(clock)
        val step = if (view == AgendaView.WEEK) 7L else 1L
        setDate(date.plusDays(days * step))
    }

    fun goToToday() {
        setDate(LocalDate.now(clock))
    }

    fun setStatusFilter(status: String) {
        savedStateHandle[KEY_STATUS] = status.ifBlank { "" }
    }

    fun retry(localId: String) {
        viewModelScope.launch { repository.retry(localId) }
    }

    /** Pull-to-refresh de la agenda: empuja pendientes y vuelve a traer el rango visible. */
    fun refresh() {
        viewModelScope.launch {
            _refreshing.value = true
            repository.refresh()
            _refreshing.value = false
        }
    }

    private fun persistPreferences() {
        viewModelScope.launch {
            val view = savedStateHandle.get<String>(KEY_VIEW).orEmpty()
            val date = savedStateHandle.get<Long>(KEY_DATE) ?: LocalDate.now().toEpochDay()
            preferences.write(view, date)
        }
    }

    companion object {
        const val KEY_VIEW = "agenda_view"
        const val KEY_DATE = "agenda_date"
        const val KEY_STATUS = "agenda_status"
    }
}

@Composable
fun AgendaScreen(
    canAdd: Boolean,
    canChange: Boolean,
    onOpen: (String) -> Unit,
    onNew: (String) -> Unit,
    initialDate: String? = null,
    initialStatus: String? = null,
    viewModel: AgendaViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val newAppointmentDescription = stringResource(R.string.fab_new_appointment)

    LaunchedEffect(initialDate, initialStatus) {
        initialDate?.let { raw ->
            runCatching { LocalDate.parse(raw) }.getOrNull()?.let(viewModel::setDate)
        }
        initialStatus?.let(viewModel::setStatusFilter)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        RefreshableContent(
            refreshing = refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.view == AgendaView.DAY,
                        onClick = { viewModel.setView(AgendaView.DAY) },
                        label = { Text(stringResource(R.string.agenda_day)) },
                    )
                    FilterChip(
                        selected = state.view == AgendaView.WEEK,
                        onClick = { viewModel.setView(AgendaView.WEEK) },
                        label = { Text(stringResource(R.string.agenda_week)) },
                    )
                }
                OutlinedButton(onClick = viewModel::goToToday) {
                    Text(stringResource(R.string.agenda_today))
                }
            }
            val (weekStart, weekEnd) = agendaWeekRange(state.date)
            val headerText = if (state.view == AgendaView.WEEK) {
                stringResource(
                    R.string.agenda_week_range,
                    formatAgendaDate(weekStart),
                    formatAgendaDate(weekEnd),
                )
            } else {
                state.date.toString()
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { viewModel.shift(-1) }) {
                    Text(stringResource(R.string.agenda_previous))
                }
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                TextButton(onClick = { viewModel.shift(1) }) {
                    Text(stringResource(R.string.agenda_next))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.statusFilter.isBlank(),
                    onClick = { viewModel.setStatusFilter("") },
                    label = { Text(stringResource(R.string.appointment_all_states)) },
                )
                AppointmentStatus.ALL.forEach { status ->
                    FilterChip(
                        selected = state.statusFilter == status,
                        onClick = { viewModel.setStatusFilter(status) },
                        label = {
                            Text(
                                "${stringResource(appointmentStatusLabel(status))} " +
                                    "${state.counts[status] ?: 0}",
                            )
                        },
                    )
                }
            }
            if (state.items.isEmpty()) {
                Text(stringResource(R.string.agenda_empty))
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = if (canAdd) 88.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.view == AgendaView.WEEK) {
                    state.dayGroups.forEach { group ->
                        item(key = "day-${group.date}") {
                            Text(
                                formatAgendaDayHeader(group.date),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier
                                    .padding(top = 8.dp)
                                    .semantics { heading() },
                            )
                        }
                        items(group.items, key = { it.localId }) { appointment ->
                            AgendaCard(
                                appointment = appointment,
                                animalName = state.animalNamesByLocalId[appointment.animalLocalId],
                                ownerName = state.ownerNamesByAnimalLocalId[appointment.animalLocalId],
                                syncError = state.syncErrors[appointment.localId],
                                canRetry = canChange,
                                onOpen = { onOpen(appointment.localId) },
                                onRetry = { viewModel.retry(appointment.localId) },
                            )
                        }
                    }
                } else {
                    items(state.items, key = { it.localId }) { appointment ->
                        AgendaCard(
                            appointment = appointment,
                            animalName = state.animalNamesByLocalId[appointment.animalLocalId],
                            ownerName = state.ownerNamesByAnimalLocalId[appointment.animalLocalId],
                            syncError = state.syncErrors[appointment.localId],
                            canRetry = canChange,
                            onOpen = { onOpen(appointment.localId) },
                            onRetry = { viewModel.retry(appointment.localId) },
                        )
                    }
                }
            }
        }
        }
        if (canAdd) {
            FloatingActionButton(
                onClick = { onNew(state.date.toString()) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { Icon(Icons.Default.Add, contentDescription = newAppointmentDescription) }
        }
    }
}

private fun formatAgendaDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))

private fun formatAgendaDayHeader(date: LocalDate): String {
    val locale = Locale.getDefault()
    val label = date.format(DateTimeFormatter.ofPattern("EEEE dd/MM", locale))
    return label.replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun AppointmentStatusBadge(status: String) {
    val container = when (status) {
        AppointmentStatus.PENDING -> MaterialTheme.colorScheme.tertiaryContainer
        AppointmentStatus.CONFIRMED -> MaterialTheme.colorScheme.primaryContainer
        AppointmentStatus.IN_CONSULTATION -> MaterialTheme.colorScheme.secondaryContainer
        AppointmentStatus.ATTENDED -> MaterialTheme.colorScheme.primary
        AppointmentStatus.CANCELLED -> MaterialTheme.colorScheme.errorContainer
        AppointmentStatus.NO_SHOW -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when (status) {
        AppointmentStatus.PENDING -> MaterialTheme.colorScheme.onTertiaryContainer
        AppointmentStatus.CONFIRMED -> MaterialTheme.colorScheme.onPrimaryContainer
        AppointmentStatus.IN_CONSULTATION -> MaterialTheme.colorScheme.onSecondaryContainer
        AppointmentStatus.ATTENDED -> MaterialTheme.colorScheme.onPrimary
        AppointmentStatus.CANCELLED -> MaterialTheme.colorScheme.onErrorContainer
        AppointmentStatus.NO_SHOW -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = stringResource(appointmentStatusLabel(status)),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun AgendaCard(
    appointment: AppointmentEntity,
    animalName: String?,
    ownerName: String?,
    syncError: String?,
    canRetry: Boolean,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    appointmentTimeRangeLabel(appointment.startAt, appointment.endAt),
                    style = MaterialTheme.typography.titleMedium,
                )
                AppointmentStatusBadge(appointment.status)
            }
            if (!animalName.isNullOrBlank()) {
                Text(animalName, style = MaterialTheme.typography.titleSmall)
            }
            if (!ownerName.isNullOrBlank()) {
                Text(
                    stringResource(R.string.agenda_tutor, ownerName),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(appointment.consultationTypeName, style = MaterialTheme.typography.bodyMedium)
            syncLabel(appointment.syncStatus)?.let { label ->
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (syncError != null) {
                Text(
                    syncError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                if (canRetry) {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }
        }
    }
}

@MedVetPreviews
@Composable
private fun AgendaCardPreview() {
    val statuses = listOf(
        AppointmentStatus.PENDING,
        AppointmentStatus.CONFIRMED,
        AppointmentStatus.IN_CONSULTATION,
        AppointmentStatus.ATTENDED,
    )
    MedVetTheme {
        Surface {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                statuses.forEachIndexed { index, status ->
                    AgendaCard(
                        appointment = AppointmentEntity(
                            localId = "prev-$index",
                            animalLocalId = "a-$index",
                            consultationTypeName = "Consulta general",
                            startAt = 1_766_401_200_000L + index * 3_600_000L,
                            endAt = 1_766_403_000_000L + index * 3_600_000L,
                            status = status,
                            syncStatus = SyncStatus.SYNCED,
                        ),
                        animalName = "Luna",
                        ownerName = "Diego Armando Paredes",
                        syncError = null,
                        canRetry = false,
                        onOpen = {},
                        onRetry = {},
                    )
                }
            }
        }
    }
}

data class AppointmentDetailUiState(
    val appointment: AppointmentEntity? = null,
    val syncError: String? = null,
)

@HiltViewModel
class AppointmentDetailViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String = savedStateHandle.get<String>(KEY_LOCAL_ID).orEmpty()
    private val _error = MutableStateFlow<ApiFailure?>(null)
    val error: StateFlow<ApiFailure?> = _error

    val uiState: StateFlow<AppointmentDetailUiState> = combine(
        repository.observeOne(localId),
        repository.observeFailedOps(),
    ) { appointment, failed ->
        AppointmentDetailUiState(
            appointment = appointment,
            syncError = failed.firstOrNull { it.entityLocalId == localId }?.lastError,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppointmentDetailUiState())

    fun transition(status: String) {
        viewModelScope.launch {
            repository.transition(localId, status).onFailure { _error.value = it.toApiFailure() }
        }
    }

    fun retry() {
        viewModelScope.launch { repository.retry(localId) }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.delete(localId)
            onDeleted()
        }
    }

    fun dismissError() {
        _error.value = null
    }

    companion object {
        const val KEY_LOCAL_ID = "localId"
    }
}

internal data class AppointmentTransitionAction(
    val target: String,
    @StringRes val labelRes: Int,
)

internal fun availableTransitions(status: String): List<AppointmentTransitionAction> = when (status) {
    AppointmentStatus.PENDING -> listOf(
        AppointmentTransitionAction(AppointmentStatus.CONFIRMED, R.string.appointment_confirm),
        AppointmentTransitionAction(AppointmentStatus.CANCELLED, R.string.appointment_cancel),
        AppointmentTransitionAction(AppointmentStatus.NO_SHOW, R.string.appointment_action_no_show),
    )
    AppointmentStatus.CONFIRMED -> listOf(
        AppointmentTransitionAction(
            AppointmentStatus.IN_CONSULTATION,
            R.string.appointment_start_consultation,
        ),
        AppointmentTransitionAction(AppointmentStatus.CANCELLED, R.string.appointment_cancel),
        AppointmentTransitionAction(AppointmentStatus.NO_SHOW, R.string.appointment_action_no_show),
    )
    AppointmentStatus.IN_CONSULTATION -> listOf(
        AppointmentTransitionAction(AppointmentStatus.CANCELLED, R.string.appointment_cancel),
    )
    else -> emptyList()
}

internal fun attendActionLabelRes(status: String): Int =
    if (status == AppointmentStatus.IN_CONSULTATION) {
        R.string.appointment_finish_attention
    } else {
        R.string.clinical_attend_appointment
    }

@Composable
fun AppointmentDetailScreen(
    canEdit: Boolean,
    canDelete: Boolean,
    canAttend: Boolean,
    canOpenAnimal: Boolean,
    onEdit: (String) -> Unit,
    onDeleted: () -> Unit,
    onAttend: (animalLocalId: String, appointmentLocalId: String) -> Unit,
    onOpenAnimal: (String) -> Unit,
    viewModel: AppointmentDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var pendingTransition by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val appointment = state.appointment
    val closed = appointment != null && appointment.status in TERMINAL_STATUSES

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.appointment_detail),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        if (appointment == null) {
            Text(stringResource(R.string.agenda_empty))
        } else {
            Text(appointment.consultationTypeName)
            Text(appointmentTimeLabel(appointment.startAt))
            Text(appointmentTimeLabel(appointment.endAt))
            Text(stringResource(appointmentStatusLabel(appointment.status)))
            if (canOpenAnimal) {
                TextButton(onClick = { onOpenAnimal(appointment.animalLocalId) }) {
                    Text(stringResource(R.string.appointment_view_animal))
                }
            }
            if (appointment.notes.isNotBlank()) {
                Text(appointment.notes, style = MaterialTheme.typography.bodySmall)
            }
            syncLabel(appointment.syncStatus)?.let { label ->
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            state.syncError?.let { detail ->
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (canEdit) {
                    TextButton(onClick = viewModel::retry) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }
            if (closed) {
                Text(stringResource(R.string.appointment_closed_notice), style = MaterialTheme.typography.bodySmall)
            }
            if (canAttend && !closed) {
                Button(
                    onClick = { onAttend(appointment.animalLocalId, appointment.localId) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(attendActionLabelRes(appointment.status)))
                }
            }
            if (canEdit && !closed) {
                Button(onClick = { onEdit(appointment.localId) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.appointment_edit))
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    availableTransitions(appointment.status).forEachIndexed { index, action ->
                        val onClick = { pendingTransition = action.target }
                        if (index == 0) {
                            Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(action.labelRes))
                            }
                        } else {
                            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(action.labelRes))
                            }
                        }
                    }
                }
            }
            if (canDelete) {
                TextButton(onClick = { confirmDelete = true }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    val transition = pendingTransition
    if (transition != null) {
        val action = availableTransitions(appointment?.status.orEmpty())
            .firstOrNull { it.target == transition }
        val actionLabel = action?.labelRes ?: appointmentStatusLabel(transition)
        AlertDialog(
            onDismissRequest = { pendingTransition = null },
            title = { Text(stringResource(actionLabel)) },
            text = {
                Text(
                    stringResource(
                        R.string.appointment_transition_confirm,
                        stringResource(appointmentStatusLabel(transition)),
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.transition(transition)
                        pendingTransition = null
                    },
                ) {
                    Text(stringResource(actionLabel))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTransition = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.appointment_delete_confirm_title)) },
            text = { Text(stringResource(R.string.appointment_delete_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        viewModel.delete(onDeleted)
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    error?.let { failure ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(failureTitle(failure))) },
            text = { Text(failure.messageText()) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

data class AppointmentFormState(
    val localId: String? = null,
    val animalLocalId: String = "",
    val clientLocalId: String = "",
    val consultationTypeName: String = "Consulta general",
    val date: String = "",
    val startTime: String = "09:00",
    val endTime: String = "10:00",
    val professionalId: String = "",
    val notes: String = "",
    val saving: Boolean = false,
    val error: ApiFailure? = null,
    val invalidTime: Boolean = false,
    val dirty: Boolean = false,
)

@HiltViewModel
class AppointmentFormViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    animals: AnimalRepository,
    private val savedStateHandle: SavedStateHandle,
    clients: ClientRepository? = null,
    private val users: UsersRepository? = null,
    private val auth: AuthGateway? = null,
) : ViewModel() {
    private val routeLocalId: String? = savedStateHandle[KEY_ROUTE_LOCAL_ID]
    private val initialAnimal: String = savedStateHandle.get<String>("animalLocalId").orEmpty()
    private val initialClient: String = savedStateHandle.get<String>("clientLocalId").orEmpty()
    private val initialDate: String = savedStateHandle.get<String>("date").orEmpty()
        .ifBlank { savedStateHandle.get<String>(KEY_DATE).orEmpty() }
        .ifBlank { LocalDate.now().toString() }
    private val restored = restoreDraft()
    private val _uiState = MutableStateFlow(
        restored?.copy(dirty = true) ?: AppointmentFormState(
            localId = routeLocalId,
            animalLocalId = initialAnimal,
            clientLocalId = initialClient,
            date = initialDate,
        ),
    )
    val uiState: StateFlow<AppointmentFormState> = _uiState
    private val _professionals = MutableStateFlow<List<UserAccount>>(emptyList())
    val professionals: StateFlow<List<UserAccount>> = _professionals

    val animals: StateFlow<List<AnimalEntity>> = animals.observe("")
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val owners: StateFlow<List<ClientEntity>> = (clients?.observeAll() ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        loadProfessionals()
        if (restored == null && routeLocalId != null) {
            viewModelScope.launch {
                repository.observeOne(routeLocalId).first()?.let { stored ->
                    val loaded = AppointmentFormState(
                        localId = stored.localId,
                        animalLocalId = stored.animalLocalId,
                        clientLocalId = initialClient,
                        consultationTypeName = stored.consultationTypeName,
                        date = Instant.ofEpochMilli(stored.startAt)
                            .atZone(ZoneId.systemDefault()).toLocalDate().toString(),
                        startTime = timeLabel(stored.startAt),
                        endTime = timeLabel(stored.endAt),
                        professionalId = stored.professionalId?.toString().orEmpty(),
                        notes = stored.notes,
                    )
                    _uiState.value = loaded
                    persist(loaded)
                }
            }
        }
    }

    private fun loadProfessionals() {
        val repository = users ?: return
        val current = (auth?.state?.value as? SessionState.LoggedIn)?.user ?: return
        if (!current.hasPermission(Permissions.USER_VIEW)) return
        viewModelScope.launch {
            repository.list(query = "", includeInactive = false).onSuccess { list ->
                _professionals.value = list
                    .filter { user ->
                        user.isActive &&
                            user.role != UserRole.RECEPCION &&
                            user.role != UserRole.ADMINISTRACION
                    }
                    .sortedBy { it.fullName.ifBlank { it.username } }
            }
        }
    }

    fun update(transform: (AppointmentFormState) -> AppointmentFormState) {
        val current = _uiState.value
        val next = transform(current)
        val marked = if (next != current) next.copy(dirty = true) else current
        _uiState.value = marked
        persist(marked)
    }

    fun applyPreset(minutes: Int) {
        val state = _uiState.value
        val end = addMinutesToTime(state.startTime, minutes) ?: return
        update { it.copy(endTime = end, invalidTime = false) }
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null, invalidTime = false)
    }

    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        if (state.saving || state.animalLocalId.isBlank() || state.consultationTypeName.isBlank()) return
        val start = combineDateTime(state.date, state.startTime)
        val end = combineDateTime(state.date, state.endTime)
        if (start == null || end == null || end <= start || end - start > MILLIS_PER_DAY) {
            _uiState.value = state.copy(invalidTime = true)
            return
        }
        val animalServerId = animals.value.firstOrNull { it.localId == state.animalLocalId }?.serverId
        viewModelScope.launch {
            _uiState.value = state.copy(saving = true)
            val result = repository.save(
                AppointmentDraft(
                    localId = state.localId,
                    animalLocalId = state.animalLocalId,
                    animalServerId = animalServerId,
                    professionalId = state.professionalId.trim().toIntOrNull(),
                    consultationTypeName = state.consultationTypeName,
                    startAt = start,
                    endAt = end,
                    notes = state.notes,
                ),
            )
            result.onSuccess {
                _uiState.value = AppointmentFormState()
                clearDraft()
                onSaved()
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(saving = false, error = error.toApiFailure())
            }
        }
    }

    private fun restoreDraft(): AppointmentFormState? {
        val local = savedStateHandle.get<String>(KEY_LOCAL_ID) ?: routeLocalId
        val animal = savedStateHandle.get<String>(KEY_ANIMAL) ?: return null
        return AppointmentFormState(
            localId = local,
            animalLocalId = animal,
            clientLocalId = savedStateHandle.get<String>(KEY_CLIENT).orEmpty().ifBlank { initialClient },
            consultationTypeName = savedStateHandle.get<String>(KEY_TYPE)
                ?: "Consulta general",
            date = savedStateHandle.get<String>(KEY_DATE).orEmpty().ifBlank { initialDate },
            startTime = savedStateHandle.get<String>(KEY_START) ?: "09:00",
            endTime = savedStateHandle.get<String>(KEY_END) ?: "10:00",
            professionalId = savedStateHandle.get<String>(KEY_PROFESSIONAL).orEmpty(),
            notes = savedStateHandle.get<String>(KEY_NOTES).orEmpty(),
        )
    }

    private fun persist(state: AppointmentFormState) {
        savedStateHandle[KEY_LOCAL_ID] = state.localId
        savedStateHandle[KEY_ANIMAL] = state.animalLocalId
        savedStateHandle[KEY_CLIENT] = state.clientLocalId
        savedStateHandle[KEY_TYPE] = state.consultationTypeName
        savedStateHandle[KEY_DATE] = state.date
        savedStateHandle[KEY_START] = state.startTime
        savedStateHandle[KEY_END] = state.endTime
        savedStateHandle[KEY_PROFESSIONAL] = state.professionalId
        savedStateHandle[KEY_NOTES] = state.notes
    }

    private fun clearDraft() {
        listOf(
            KEY_LOCAL_ID, KEY_ANIMAL, KEY_CLIENT, KEY_TYPE, KEY_DATE, KEY_START, KEY_END,
            KEY_PROFESSIONAL, KEY_NOTES,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private fun combineDateTime(date: String, time: String): Long? {
        val parsedDate = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
        val parsedTime = runCatching {
            LocalTime.parse(time, DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrNull() ?: return null
        return parsedDate.atTime(parsedTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun timeLabel(epochMillis: Long): String =
        java.time.Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
        private const val KEY_ROUTE_LOCAL_ID = "localId"
        private const val KEY_LOCAL_ID = "draft_appointment_local_id"
        private const val KEY_ANIMAL = "draft_appointment_animal"
        private const val KEY_TYPE = "draft_appointment_type"
        private const val KEY_DATE = "draft_appointment_date"
        private const val KEY_CLIENT = "draft_appointment_client"
        const val KEY_START = "draft_appointment_start"
        private const val KEY_END = "draft_appointment_end"
        private const val KEY_PROFESSIONAL = "draft_appointment_professional"
        private const val KEY_NOTES = "draft_appointment_notes"
    }
}

@Composable
fun AppointmentFormScreen(
    onDone: () -> Unit,
    onNewAnimal: (() -> Unit)? = null,
    viewModel: AppointmentFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val animals by viewModel.animals.collectAsStateWithLifecycle()
    val owners by viewModel.owners.collectAsStateWithLifecycle()
    val professionals by viewModel.professionals.collectAsStateWithLifecycle()
    val ownerNames = owners.associate { it.localId to it.name }
    val animalOptions = animals.map { animal ->
        val owner = ownerNames[animal.ownerLocalId]
        animal.localId to if (owner.isNullOrBlank()) animal.name else "${animal.name} · $owner"
    }
    val professionalOptions = buildList {
        add("" to stringResource(R.string.professional_none))
        professionals.forEach { professional ->
            add(
                professional.id.toString() to
                    professional.fullName.ifBlank { professional.username },
            )
        }
        val selected = state.professionalId
        if (selected.isNotBlank() && none { it.first == selected }) {
            add(selected to stringResource(R.string.professional_unknown, selected))
        }
    }

    DiscardChangesHandler(dirty = state.dirty, onDiscard = onDone)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(
                if (state.localId == null) R.string.appointment_new else R.string.appointment_edit,
            ),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        if (animals.isEmpty()) {
            Text(stringResource(R.string.agenda_empty))
        }
        Selector(
            label = "${stringResource(R.string.field_animal)} *",
            options = animalOptions,
            selectedKey = state.animalLocalId.takeIf { it.isNotBlank() },
            onSelect = { localId -> viewModel.update { it.copy(animalLocalId = localId) } },
            searchThreshold = 0,
            actionLabel = onNewAnimal?.let { "+ ${stringResource(R.string.animal_new)}" },
            onAction = onNewAnimal,
        )
        FormTextField(
            value = state.consultationTypeName,
            onValueChange = { value -> viewModel.update { it.copy(consultationTypeName = value) } },
            label = "${stringResource(R.string.field_consultation_type)} *",
        )
        DateField(
            label = stringResource(R.string.field_date),
            value = state.date,
            onChange = { value -> viewModel.update { it.copy(date = value) } },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeField(
                label = stringResource(R.string.field_start_time),
                value = state.startTime,
                onChange = { value -> viewModel.update { it.copy(startTime = value, invalidTime = false) } },
                modifier = Modifier.weight(1f),
            )
            TimeField(
                label = stringResource(R.string.field_end_time),
                value = state.endTime,
                onChange = { value -> viewModel.update { it.copy(endTime = value, invalidTime = false) } },
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                15 to R.string.preset_15m,
                30 to R.string.preset_30m,
                60 to R.string.preset_60m,
            ).forEach { (minutes, label) ->
                TextButton(onClick = { viewModel.applyPreset(minutes) }) {
                    Text(stringResource(label))
                }
            }
        }
        if (state.invalidTime) {
            Text(
                stringResource(R.string.appointment_invalid_time),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Selector(
            label = stringResource(R.string.field_professional),
            options = professionalOptions,
            selectedKey = state.professionalId,
            onSelect = { key -> viewModel.update { it.copy(professionalId = key) } },
            searchThreshold = 0,
        )
        OutlinedTextField(
            value = state.notes,
            onValueChange = { value -> viewModel.update { it.copy(notes = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { viewModel.save(onDone) },
            enabled = !state.saving && state.animalLocalId.isNotBlank() &&
                state.consultationTypeName.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.saving) R.string.form_saving else R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }
    val failure = state.error
    if (failure is ApiFailure.Conflict) {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(R.string.appointment_overlap)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.appointment_overlap_detail))
                    failure.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                        Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeField(
                            label = stringResource(R.string.field_start_time),
                            value = state.startTime,
                            onChange = { value ->
                                viewModel.update { it.copy(startTime = value, invalidTime = false) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TimeField(
                            label = stringResource(R.string.field_end_time),
                            value = state.endTime,
                            onChange = { value ->
                                viewModel.update { it.copy(endTime = value, invalidTime = false) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (state.invalidTime) {
                        Text(
                            stringResource(R.string.appointment_invalid_time),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.dismissError()
                        viewModel.save(onDone)
                    },
                    enabled = !state.saving,
                ) {
                    Text(stringResource(R.string.appointment_overlap_save))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    } else if (failure != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(failureTitle(failure))) },
            text = { Text(failure.messageText()) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
