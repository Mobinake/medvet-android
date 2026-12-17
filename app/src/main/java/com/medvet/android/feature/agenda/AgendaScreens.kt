package com.medvet.android.feature.agenda

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.medvet.android.core.sync.SyncWindow
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.AppointmentEntity
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.AppointmentDraft
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.domain.model.AppointmentStatus
import com.medvet.android.feature.clients.syncLabel
import com.medvet.android.ui.appointmentStatusLabel
import com.medvet.android.ui.appointmentTimeLabel
import com.medvet.android.ui.messageRes
import com.medvet.android.ui.messageText
import com.medvet.android.ui.RefreshableContent
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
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

internal fun agendaRange(date: LocalDate, view: AgendaView): Pair<Long, Long> {
    val start = if (view == AgendaView.WEEK) date.with(DayOfWeek.MONDAY) else date
    val end = start.plusDays(if (view == AgendaView.WEEK) 7L else 1L)
    return start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() to
        end.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

data class AgendaUiState(
    val date: LocalDate = LocalDate.now(),
    val view: AgendaView = AgendaView.DAY,
    val statusFilter: String = "",
    val items: List<AppointmentEntity> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val syncErrors: Map<String, String> = emptyMap(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AgendaViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    private val preferences: AgendaPreferencesStorage,
    private val savedStateHandle: SavedStateHandle,
    private val window: SyncWindow = SyncWindow(),
) : ViewModel() {
    private val defaultEpochDay = LocalDate.now().toEpochDay()
    private val viewWire = savedStateHandle.getStateFlow(KEY_VIEW, AgendaView.DAY.wire)
    private val dateEpochDay = savedStateHandle.getStateFlow(KEY_DATE, defaultEpochDay)
    private val statusFilter = savedStateHandle.getStateFlow(KEY_STATUS, "")
    private var userSelected = false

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
        ) { items, failed -> items to failed }
            .map { (items, failed) ->
                AgendaUiState(
                    date = date,
                    view = view,
                    statusFilter = status,
                    items = if (status.isBlank()) items else items.filter { it.status == status },
                    counts = AppointmentStatus.ALL.associateWith { state ->
                        items.count { it.status == state }
                    },
                    syncErrors = failed.mapNotNull { op ->
                        op.lastError?.let { message -> op.entityLocalId to message }
                    }.toMap(),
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
            ?: LocalDate.now()
        val step = if (view == AgendaView.WEEK) 7L else 1L
        setDate(date.plusDays(days * step))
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
    viewModel: AgendaViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val newAppointmentDescription = stringResource(R.string.fab_new_appointment)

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
            ) {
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { viewModel.shift(-1) }) {
                    Text(stringResource(R.string.agenda_previous))
                }
                Text(state.date.toString(), style = MaterialTheme.typography.titleMedium)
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.items, key = { it.localId }) { appointment ->
                    AgendaCard(
                        appointment = appointment,
                        syncError = state.syncErrors[appointment.localId],
                        canRetry = canChange,
                        onOpen = { onOpen(appointment.localId) },
                        onRetry = { viewModel.retry(appointment.localId) },
                    )
                }
            }
        }
        }
        if (canAdd) {
            FloatingActionButton(
                onClick = { onNew(state.date.toString()) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .semantics { contentDescription = newAppointmentDescription },
            ) { Text("+") }
        }
    }
}

@Composable
private fun AgendaCard(
    appointment: AppointmentEntity,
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
        Column(modifier = Modifier.padding(12.dp)) {
            Text(appointmentTimeLabel(appointment.startAt))
            Text(appointment.consultationTypeName, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(appointmentStatusLabel(appointment.status)),
                style = MaterialTheme.typography.labelSmall,
            )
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

@Composable
fun AppointmentDetailScreen(
    canEdit: Boolean,
    canDelete: Boolean,
    canAttend: Boolean,
    onEdit: (String) -> Unit,
    onDeleted: () -> Unit,
    onAttend: (animalLocalId: String, appointmentLocalId: String) -> Unit,
    viewModel: AppointmentDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var pendingTransition by rememberSaveable { mutableStateOf<String?>(null) }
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
        Text(stringResource(R.string.appointment_detail), style = MaterialTheme.typography.titleLarge)
        if (appointment == null) {
            Text(stringResource(R.string.agenda_empty))
        } else {
            Text(appointment.consultationTypeName)
            Text(appointmentTimeLabel(appointment.startAt))
            Text(appointmentTimeLabel(appointment.endAt))
            Text(stringResource(appointmentStatusLabel(appointment.status)))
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
                    Text(stringResource(R.string.clinical_attend_appointment))
                }
            }
            if (canEdit && !closed) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onEdit(appointment.localId) }) {
                        Text(stringResource(R.string.appointment_edit))
                    }
                    when (appointment.status) {
                        AppointmentStatus.PENDING -> Button(
                            onClick = { pendingTransition = AppointmentStatus.CONFIRMED },
                        ) {
                            Text(stringResource(R.string.appointment_confirm))
                        }

                        AppointmentStatus.CONFIRMED -> Button(
                            onClick = { pendingTransition = AppointmentStatus.IN_CONSULTATION },
                        ) {
                            Text(stringResource(R.string.appointment_start_consultation))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pendingTransition = AppointmentStatus.CANCELLED }) {
                        Text(stringResource(R.string.appointment_cancel))
                    }
                    Button(onClick = { pendingTransition = AppointmentStatus.NO_SHOW }) {
                        Text(stringResource(R.string.appointment_no_show))
                    }
                }
            }
            if (canDelete) {
                TextButton(onClick = { viewModel.delete(onDeleted) }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    val transition = pendingTransition
    if (transition != null) {
        AlertDialog(
            onDismissRequest = { pendingTransition = null },
            title = { Text(stringResource(appointmentStatusLabel(transition))) },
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
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTransition = null }) {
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
)

@HiltViewModel
class AppointmentFormViewModel @Inject constructor(
    private val repository: AppointmentRepository,
    animals: AnimalRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val routeLocalId: String? = savedStateHandle[KEY_ROUTE_LOCAL_ID]
    private val initialAnimal: String = savedStateHandle.get<String>("animalLocalId").orEmpty()
    private val initialClient: String = savedStateHandle.get<String>("clientLocalId").orEmpty()
    private val initialDate: String = savedStateHandle.get<String>("date").orEmpty()
        .ifBlank { savedStateHandle.get<String>(KEY_DATE).orEmpty() }
        .ifBlank { LocalDate.now().toString() }
    private val restored = restoreDraft()
    private val _uiState = MutableStateFlow(
        restored ?: AppointmentFormState(
            localId = routeLocalId,
            animalLocalId = initialAnimal,
            clientLocalId = initialClient,
            date = initialDate,
        ),
    )
    val uiState: StateFlow<AppointmentFormState> = _uiState

    val animals: StateFlow<List<AnimalEntity>> = animals.observe("")
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        if (restored == null && routeLocalId != null) {
            viewModelScope.launch {
                repository.observeOne(routeLocalId).first()?.let { stored ->
                    val loaded = AppointmentFormState(
                        localId = stored.localId,
                        animalLocalId = stored.animalLocalId,
                        clientLocalId = initialClient,
                        consultationTypeName = stored.consultationTypeName,
                        date = java.time.Instant.ofEpochMilli(stored.startAt)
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

    fun update(transform: (AppointmentFormState) -> AppointmentFormState) {
        val next = transform(_uiState.value)
        _uiState.value = next
        persist(next)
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
    viewModel: AppointmentFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val animals by viewModel.animals.collectAsStateWithLifecycle()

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
        )
        if (animals.isEmpty()) {
            Text(stringResource(R.string.agenda_empty))
        }
        AnimalSelector(
            animals = animals,
            selectedLocalId = state.animalLocalId,
            onSelect = { localId -> viewModel.update { it.copy(animalLocalId = localId) } },
        )
        OutlinedTextField(
            value = state.consultationTypeName,
            onValueChange = { value -> viewModel.update { it.copy(consultationTypeName = value) } },
            label = { Text(stringResource(R.string.field_consultation_type)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.date,
            onValueChange = { value -> viewModel.update { it.copy(date = value) } },
            label = { Text(stringResource(R.string.field_date)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.startTime,
                onValueChange = { value -> viewModel.update { it.copy(startTime = value) } },
                label = { Text(stringResource(R.string.field_start_time)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.endTime,
                onValueChange = { value -> viewModel.update { it.copy(endTime = value) } },
                label = { Text(stringResource(R.string.field_end_time)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = state.professionalId,
            onValueChange = { value -> viewModel.update { it.copy(professionalId = value) } },
            label = { Text(stringResource(R.string.field_professional)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.notes,
            onValueChange = { value -> viewModel.update { it.copy(notes = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { viewModel.save(onDone) },
            enabled = !state.saving && state.animalLocalId.isNotBlank() &&
                state.consultationTypeName.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }
    val failure = state.error
    val titleRes = when {
        state.invalidTime -> R.string.error_validation
        failure != null -> failureTitle(failure)
        else -> null
    }
    if (titleRes != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(titleRes)) },
            text = {
                Text(
                    if (state.invalidTime) {
                        stringResource(R.string.appointment_invalid_time)
                    } else {
                        failure?.messageText().orEmpty()
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnimalSelector(
    animals: List<AnimalEntity>,
    selectedLocalId: String,
    onSelect: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val selectedName = animals.firstOrNull { it.localId == selectedLocalId }?.name.orEmpty()
    val matches = animals.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { open -> expanded = open },
    ) {
        OutlinedTextField(
            value = if (expanded) query else selectedName,
            onValueChange = { value ->
                query = value
                expanded = true
            },
            label = { Text(stringResource(R.string.field_animal)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            if (matches.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.empty_list)) },
                    onClick = { expanded = false },
                    enabled = false,
                )
            }
            matches.forEach { animal ->
                DropdownMenuItem(
                    text = { Text(animal.name) },
                    onClick = {
                        onSelect(animal.localId)
                        query = ""
                        expanded = false
                    },
                )
            }
        }
    }
}
