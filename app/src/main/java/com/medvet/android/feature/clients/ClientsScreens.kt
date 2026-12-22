package com.medvet.android.feature.clients

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.ClientServiceRow
import com.medvet.android.data.local.ClientWithContacts
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.TimelineDao
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.ClientDraft
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.data.repository.ContactDraft
import com.medvet.android.domain.model.canRetryWrite
import com.medvet.android.feature.animals.ageLabel
import com.medvet.android.feature.clinical.syncStatusOf
import com.medvet.android.feature.clinical.timelineKindLabel
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.RefreshableContent
import com.medvet.android.ui.theme.MedVetPreviews
import com.medvet.android.ui.theme.MedVetTheme
import com.medvet.android.ui.openExternalUri
import com.medvet.android.ui.phoneDigits
import com.medvet.android.ui.telUri
import com.medvet.android.ui.whatsAppUri
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ClientsUiState(
    val clients: List<ClientWithContacts> = emptyList(),
    val pending: Int = 0,
    val query: String = "",
    val conflicts: List<ClientWithContacts> = emptyList(),
    val conflictErrors: Map<String, String> = emptyMap(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientsViewModel @Inject constructor(
    private val repository: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val query = savedStateHandle.getStateFlow("query", "")

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    val uiState: StateFlow<ClientsUiState> = combine(
        query.flatMapLatest { repository.observe(it) },
        repository.observePendingCount(),
        repository.observeFailedOps(),
        query,
    ) { clients, pending, ops, currentQuery ->
        ClientsUiState(
            clients = clients,
            pending = pending,
            conflicts = clients.filter { it.client.syncStatus == SyncStatus.FAILED_CONFLICT },
            conflictErrors = ops.associate { it.entityLocalId to it.lastError.orEmpty() },
            query = currentQuery,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClientsUiState())

    fun onQueryChange(value: String) {
        savedStateHandle["query"] = value
    }

    fun retry(localId: String) {
        viewModelScope.launch { repository.retry(localId) }
    }

    /** Pull-to-refresh: fuerza push + pull y deja la lista al dia. */
    fun refresh() {
        viewModelScope.launch {
            _refreshing.value = true
            repository.refresh()
            _refreshing.value = false
        }
    }
}

data class ClientFormState(
    val localId: String? = null,
    val name: String = "",
    val cedula: String = "",
    val email: String = "",
    val phone: String = "",
    val cellphone: String = "",
    val zipcode: String = "",
    val street: String = "",
    val streetComplement: String = "",
    val number: String = "",
    val district: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "PY",
    val note: String = "",
    val contacts: List<ContactDraft> = emptyList(),
    val duplicateWarning: Boolean = false,
    val pendingExitAfterDuplicate: Boolean = false,
    val saving: Boolean = false,
    val dirty: Boolean = false,
)

@HiltViewModel
class ClientFormViewModel @Inject constructor(
    private val repository: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String? = savedStateHandle["localId"]
    private val serverId: Int? = savedStateHandle["serverId"]
    private val restored = restoreDraft()
    private val _uiState = MutableStateFlow(
        restored?.copy(dirty = true) ?: ClientFormState(localId = localId),
    )
    val uiState: StateFlow<ClientFormState> = _uiState

    init {
        if (restored == null) {
            viewModelScope.launch {
                val resolvedId = localId ?: serverId?.let { id ->
                    repository.observeAll().first().firstOrNull { it.serverId == id }?.localId
                } ?: return@launch
                load(resolvedId)
            }
        }
    }

    private suspend fun load(id: String) {
        repository.observeOne(id).first()?.let { stored ->
            val loaded = ClientFormState(
                localId = stored.client.localId,
                name = stored.client.name,
                cedula = stored.client.cedula,
                email = stored.client.email.orEmpty(),
                phone = stored.client.phone,
                cellphone = stored.client.cellphone,
                zipcode = stored.client.zipcode,
                street = stored.client.street,
                streetComplement = stored.client.streetComplement,
                number = stored.client.number?.toString().orEmpty(),
                district = stored.client.district,
                city = stored.client.city,
                state = stored.client.state,
                country = stored.client.country,
                note = stored.client.note,
                contacts = stored.contacts.map {
                    ContactDraft(it.name, it.phone, it.cellphone)
                },
            )
            _uiState.value = loaded
            persist(loaded)
        }
    }

    fun update(transform: (ClientFormState) -> ClientFormState) {
        val current = _uiState.value
        val next = transform(current)
        val marked = if (next != current) next.copy(dirty = true) else current
        _uiState.value = marked
        persist(marked)
    }

    fun requestSave(onSaved: (String) -> Unit) {
        val state = _uiState.value
        if (state.name.isBlank() || state.saving) return
        viewModelScope.launch {
            if (repository.hasDuplicateName(state.name, state.localId.orEmpty())) {
                _uiState.value = _uiState.value.copy(
                    duplicateWarning = true,
                    pendingExitAfterDuplicate = false,
                )
            } else {
                performSave(onSaved)
            }
        }
    }

    fun requestExit(onExit: () -> Unit) {
        val state = _uiState.value
        viewModelScope.launch {
            if (state.name.isNotBlank() && repository.hasDuplicateName(state.name, state.localId.orEmpty())) {
                _uiState.value = _uiState.value.copy(
                    duplicateWarning = true,
                    pendingExitAfterDuplicate = true,
                )
            } else {
                onExit()
            }
        }
    }

    fun confirmDuplicate(onSaved: (String) -> Unit, onExit: () -> Unit) {
        val exit = _uiState.value.pendingExitAfterDuplicate
        _uiState.value = _uiState.value.copy(
            duplicateWarning = false,
            pendingExitAfterDuplicate = false,
        )
        if (exit) onExit() else performSave(onSaved)
    }

    fun dismissDuplicate() {
        _uiState.value = _uiState.value.copy(
            duplicateWarning = false,
            pendingExitAfterDuplicate = false,
        )
    }

    private fun performSave(onSaved: (String) -> Unit) {
        val state = _uiState.value
        if (state.name.isBlank()) return
        viewModelScope.launch {
            _uiState.value = state.copy(saving = true)
            val id = repository.save(
                ClientDraft(
                    localId = state.localId,
                    name = state.name,
                    cedula = state.cedula,
                    email = state.email.ifBlank { null },
                    phone = state.phone,
                    cellphone = state.cellphone,
                    zipcode = state.zipcode,
                    street = state.street,
                    streetComplement = state.streetComplement,
                    number = state.number.trim().toIntOrNull(),
                    district = state.district,
                    city = state.city,
                    state = state.state,
                    country = state.country.ifBlank { "PY" },
                    note = state.note,
                    contacts = state.contacts,
                ),
            )
            _uiState.value = _uiState.value.copy(saving = false)
            clearDraft()
            onSaved(id)
        }
    }

    private fun restoreDraft(): ClientFormState? {
        val name = savedStateHandle.get<String>(KEY_NAME) ?: return null
        val names = savedStateHandle.get<ArrayList<String>>(KEY_CONTACT_NAMES)?.toList().orEmpty()
        val phones = savedStateHandle.get<ArrayList<String>>(KEY_CONTACT_PHONES)?.toList().orEmpty()
        val cellphones = savedStateHandle.get<ArrayList<String>>(KEY_CONTACT_CELLPHONES)?.toList().orEmpty()
        return ClientFormState(
            localId = savedStateHandle.get<String>(KEY_LOCAL_ID),
            name = name,
            cedula = savedStateHandle.get<String>(KEY_CEDULA).orEmpty(),
            email = savedStateHandle.get<String>(KEY_EMAIL).orEmpty(),
            phone = savedStateHandle.get<String>(KEY_PHONE).orEmpty(),
            cellphone = savedStateHandle.get<String>(KEY_CELLPHONE).orEmpty(),
            zipcode = savedStateHandle.get<String>(KEY_ZIPCODE).orEmpty(),
            street = savedStateHandle.get<String>(KEY_STREET).orEmpty(),
            streetComplement = savedStateHandle.get<String>(KEY_STREET_COMPLEMENT).orEmpty(),
            number = savedStateHandle.get<String>(KEY_NUMBER).orEmpty(),
            district = savedStateHandle.get<String>(KEY_DISTRICT).orEmpty(),
            city = savedStateHandle.get<String>(KEY_CITY).orEmpty(),
            state = savedStateHandle.get<String>(KEY_STATE).orEmpty(),
            country = savedStateHandle.get<String>(KEY_COUNTRY) ?: "PY",
            note = savedStateHandle.get<String>(KEY_NOTE).orEmpty(),
            contacts = names.indices.map { index ->
                ContactDraft(
                    names[index],
                    phones.getOrNull(index).orEmpty(),
                    cellphones.getOrNull(index).orEmpty(),
                )
            },
        )
    }

    private fun persist(state: ClientFormState) {
        savedStateHandle[KEY_LOCAL_ID] = state.localId
        savedStateHandle[KEY_NAME] = state.name
        savedStateHandle[KEY_CEDULA] = state.cedula
        savedStateHandle[KEY_EMAIL] = state.email
        savedStateHandle[KEY_PHONE] = state.phone
        savedStateHandle[KEY_CELLPHONE] = state.cellphone
        savedStateHandle[KEY_ZIPCODE] = state.zipcode
        savedStateHandle[KEY_STREET] = state.street
        savedStateHandle[KEY_STREET_COMPLEMENT] = state.streetComplement
        savedStateHandle[KEY_NUMBER] = state.number
        savedStateHandle[KEY_DISTRICT] = state.district
        savedStateHandle[KEY_CITY] = state.city
        savedStateHandle[KEY_STATE] = state.state
        savedStateHandle[KEY_COUNTRY] = state.country
        savedStateHandle[KEY_NOTE] = state.note
        savedStateHandle[KEY_CONTACT_NAMES] = ArrayList(state.contacts.map { it.name })
        savedStateHandle[KEY_CONTACT_PHONES] = ArrayList(state.contacts.map { it.phone })
        savedStateHandle[KEY_CONTACT_CELLPHONES] = ArrayList(state.contacts.map { it.cellphone })
    }

    private fun clearDraft() {
        listOf(
            KEY_NAME, KEY_CEDULA, KEY_EMAIL, KEY_PHONE, KEY_CELLPHONE, KEY_ZIPCODE,
            KEY_STREET, KEY_STREET_COMPLEMENT, KEY_NUMBER, KEY_DISTRICT, KEY_CITY,
            KEY_STATE, KEY_COUNTRY, KEY_NOTE, KEY_CONTACT_NAMES, KEY_CONTACT_PHONES,
            KEY_CONTACT_CELLPHONES,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private companion object {
        const val KEY_LOCAL_ID = "draft_local_id"
        const val KEY_NAME = "draft_name"
        const val KEY_CEDULA = "draft_cedula"
        const val KEY_EMAIL = "draft_email"
        const val KEY_PHONE = "draft_phone"
        const val KEY_CELLPHONE = "draft_cellphone"
        const val KEY_ZIPCODE = "draft_zipcode"
        const val KEY_STREET = "draft_street"
        const val KEY_STREET_COMPLEMENT = "draft_street_complement"
        const val KEY_NUMBER = "draft_number"
        const val KEY_DISTRICT = "draft_district"
        const val KEY_CITY = "draft_city"
        const val KEY_STATE = "draft_state"
        const val KEY_COUNTRY = "draft_country"
        const val KEY_NOTE = "draft_note"
        const val KEY_CONTACT_NAMES = "draft_contact_names"
        const val KEY_CONTACT_PHONES = "draft_contact_phones"
        const val KEY_CONTACT_CELLPHONES = "draft_contact_cellphones"
    }
}

data class ClientDetailState(
    val client: ClientWithContacts? = null,
    val animals: List<AnimalEntity> = emptyList(),
    val services: List<ClientServiceRow> = emptyList(),
    val selectedTab: Int = 0,
)

data class ClientDeleteState(val animalCount: Int? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientDetailViewModel @Inject constructor(
    private val clients: ClientRepository,
    animals: AnimalRepository,
    timelines: TimelineDao,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String = savedStateHandle["localId"] ?: ""
    private val selectedTab = savedStateHandle.getStateFlow("client_detail_tab", 0)
    private val canViewClinical = MutableStateFlow(false)

    private val _deleteState = MutableStateFlow<ClientDeleteState?>(null)
    val deleteState: StateFlow<ClientDeleteState?> = _deleteState

    val uiState: StateFlow<ClientDetailState> = combine(
        clients.observeOne(localId),
        animals.observeByOwner(localId),
        canViewClinical.flatMapLatest { allowed ->
            if (allowed) timelines.observeClientServices(localId) else flowOf(emptyList())
        },
        selectedTab,
    ) { client, animalList, serviceList, tab ->
        ClientDetailState(
            client = client,
            animals = animalList,
            services = serviceList,
            selectedTab = tab,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClientDetailState())

    fun setCanViewClinical(allowed: Boolean) {
        canViewClinical.value = allowed
    }

    fun selectTab(index: Int) {
        savedStateHandle["client_detail_tab"] = index
    }

    fun requestDelete() {
        viewModelScope.launch {
            _deleteState.value = ClientDeleteState(animalCount = clients.clientDeleteCheck(localId))
        }
    }

    fun cancelDelete() {
        _deleteState.value = null
    }

    fun confirmDelete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            clients.delete(localId)
            _deleteState.value = null
            onDeleted()
        }
    }
}

@Composable
fun ClientsScreen(
    canAdd: Boolean,
    canChange: Boolean,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    viewModel: ClientsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val newClientDescription = stringResource(R.string.fab_new_client)
    val canRetry = canRetryWrite(canAdd = canAdd, canChange = canChange)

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
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text(stringResource(R.string.search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.pending > 0) {
                Text(
                    text = "${stringResource(R.string.sync_pending)}: ${state.pending}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (state.conflicts.isNotEmpty()) {
                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.sync_conflict),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        state.conflicts.forEach { item ->
                            val error = state.conflictErrors[item.client.localId].orEmpty()
                            Text(
                                text = "${item.client.name}: ${error.ifBlank { stringResource(R.string.sync_conflict) }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (canRetry) {
                                TextButton(onClick = { viewModel.retry(item.client.localId) }) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }
                    }
                }
            }
            if (state.clients.isEmpty()) {
                Text(stringResource(R.string.empty_list))
            }
            LazyColumn(
                contentPadding = PaddingValues(bottom = if (canAdd) 88.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.clients, key = { it.client.localId }) { item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(item.client.localId) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(item.client.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOf(item.client.cedula, item.client.cellphone, item.client.city)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            syncLabel(item.client.syncStatus)?.let {
                                Text(
                                    text = stringResource(it),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        if (canAdd) {
            FloatingActionButton(
                onClick = onNew,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { Icon(Icons.Default.Add, contentDescription = newClientDescription) }
        }
    }
}

@Composable
fun ClientFormScreen(
    onDone: () -> Unit,
    viewModel: ClientFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val nameError = if (state.dirty && state.name.isBlank()) stringResource(R.string.error_required) else null
    val emailError = if (state.email.isNotBlank() && !state.email.contains("@")) {
        stringResource(R.string.error_invalid_email)
    } else {
        null
    }

    DiscardChangesHandler(dirty = state.dirty, onDiscard = { viewModel.requestExit(onDone) })

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FormTextField(
            value = state.name,
            onValueChange = { value -> viewModel.update { it.copy(name = value) } },
            label = "${stringResource(R.string.field_full_name)} *",
            imeAction = ImeAction.Next,
            isError = nameError != null,
            supportingText = nameError,
        )
        FormTextField(
            value = state.cedula,
            onValueChange = { value -> viewModel.update { it.copy(cedula = value) } },
            label = stringResource(R.string.field_cedula),
        )
        FormTextField(
            value = state.phone,
            onValueChange = { value -> viewModel.update { it.copy(phone = value) } },
            label = stringResource(R.string.field_phone),
            keyboardType = KeyboardType.Phone,
        )
        FormTextField(
            value = state.cellphone,
            onValueChange = { value -> viewModel.update { it.copy(cellphone = value) } },
            label = stringResource(R.string.field_cellphone),
            keyboardType = KeyboardType.Phone,
        )
        FormTextField(
            value = state.email,
            onValueChange = { value -> viewModel.update { it.copy(email = value) } },
            label = stringResource(R.string.field_email),
            keyboardType = KeyboardType.Email,
            isError = emailError != null,
            supportingText = emailError,
        )
        FormTextField(
            value = state.zipcode,
            onValueChange = { value -> viewModel.update { it.copy(zipcode = value) } },
            label = stringResource(R.string.field_zipcode),
        )
        FormTextField(
            value = state.street,
            onValueChange = { value -> viewModel.update { it.copy(street = value) } },
            label = stringResource(R.string.field_street),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.number,
                onValueChange = { value -> viewModel.update { it.copy(number = value) } },
                label = { Text(stringResource(R.string.field_number)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.streetComplement,
                onValueChange = { value -> viewModel.update { it.copy(streetComplement = value) } },
                label = { Text(stringResource(R.string.field_street_complement)) },
                singleLine = true,
                modifier = Modifier.weight(2f),
            )
        }
        FormTextField(
            value = state.district,
            onValueChange = { value -> viewModel.update { it.copy(district = value) } },
            label = stringResource(R.string.field_district),
        )
        FormTextField(
            value = state.city,
            onValueChange = { value -> viewModel.update { it.copy(city = value) } },
            label = stringResource(R.string.field_city),
        )
        FormTextField(
            value = state.state,
            onValueChange = { value -> viewModel.update { it.copy(state = value) } },
            label = stringResource(R.string.field_state),
        )
        FormTextField(
            value = state.country,
            onValueChange = { value -> viewModel.update { it.copy(country = value) } },
            label = stringResource(R.string.field_country),
        )
        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> viewModel.update { it.copy(note = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        Text(stringResource(R.string.contacts), style = MaterialTheme.typography.titleSmall)
        state.contacts.forEachIndexed { index, contact ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    FormTextField(
                        value = contact.name,
                        onValueChange = { value ->
                            viewModel.update { current ->
                                current.copy(
                                    contacts = current.contacts.mapIndexed { i, item ->
                                        if (i == index) item.copy(name = value) else item
                                    },
                                )
                            }
                        },
                        label = stringResource(R.string.field_full_name),
                    )
                    FormTextField(
                        value = contact.phone,
                        onValueChange = { value ->
                            viewModel.update { current ->
                                current.copy(
                                    contacts = current.contacts.mapIndexed { i, item ->
                                        if (i == index) item.copy(phone = value) else item
                                    },
                                )
                            }
                        },
                        label = stringResource(R.string.field_phone),
                        keyboardType = KeyboardType.Phone,
                    )
                    FormTextField(
                        value = contact.cellphone,
                        onValueChange = { value ->
                            viewModel.update { current ->
                                current.copy(
                                    contacts = current.contacts.mapIndexed { i, item ->
                                        if (i == index) item.copy(cellphone = value) else item
                                    },
                                )
                            }
                        },
                        label = stringResource(R.string.field_cellphone),
                        keyboardType = KeyboardType.Phone,
                    )
                    TextButton(
                        onClick = {
                            viewModel.update { current ->
                                current.copy(contacts = current.contacts.filterIndexed { i, _ -> i != index })
                            }
                        },
                    ) {
                        Text(stringResource(R.string.delete))
                    }
                }
            }
        }
        TextButton(
            onClick = { viewModel.update { it.copy(contacts = it.contacts + ContactDraft()) } },
        ) {
            Text(stringResource(R.string.contact_add))
        }

        Button(
            onClick = { viewModel.requestSave { onDone() } },
            enabled = !state.saving && state.name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.saving) R.string.form_saving else R.string.save))
        }
        TextButton(onClick = { viewModel.requestExit(onDone) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }

    if (state.duplicateWarning) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDuplicate,
            title = { Text(stringResource(R.string.duplicate_name_title)) },
            text = { Text(stringResource(R.string.duplicate_name_warning)) },
            confirmButton = {
                Button(onClick = { viewModel.confirmDuplicate({ onDone() }, onDone) }) {
                    Text(
                        stringResource(
                            if (state.pendingExitAfterDuplicate) {
                                R.string.duplicate_exit_action
                            } else {
                                R.string.duplicate_save_action
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDuplicate) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
fun ClientDetailScreen(
    canEdit: Boolean,
    canAddAnimal: Boolean,
    canDelete: Boolean,
    canViewPayments: Boolean,
    canViewClinical: Boolean,
    canViewAnimals: Boolean,
    canScheduleAppointment: Boolean,
    canViewDocuments: Boolean,
    onOpenDocuments: (Int, String) -> Unit,
    onEdit: (String) -> Unit,
    onNewAnimal: (String) -> Unit,
    onOpenAnimal: (String) -> Unit,
    onScheduleAppointment: (String, String?) -> Unit,
    onOpenUnpaid: (Int, String) -> Unit,
    onDeleted: () -> Unit,
    viewModel: ClientDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val deleteState by viewModel.deleteState.collectAsStateWithLifecycle()
    val client = state.client?.client
    val context = LocalContext.current
    val showServicesTab = canViewClinical || canViewPayments
    val activeTab = if (showServicesTab) state.selectedTab else 0

    LaunchedEffect(canViewClinical) {
        viewModel.setCanViewClinical(canViewClinical)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        client?.let {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = it.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (canEdit) {
                    TextButton(
                        onClick = { onEdit(it.localId) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.users_edit))
                    }
                }
            }
            val phone = it.cellphone.ifBlank { it.phone }
            QuickContactActions(
                phone = phone,
                canScheduleAppointment = canScheduleAppointment,
                onCall = { telUri(phone)?.let { uri -> openExternalUri(context, uri) } },
                onWhatsApp = { whatsAppUri(phone)?.let { uri -> openExternalUri(context, uri) } },
                onScheduleAppointment = { onScheduleAppointment(it.localId, null) },
            )
            if (canViewDocuments) {
                it.serverId?.let { serverId ->
                    Button(
                        onClick = { onOpenDocuments(serverId, it.name) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.nav_documents))
                    }
                }
            }
            Text(
                "${stringResource(R.string.field_cedula)}: ${it.cedula.ifBlank { "-" }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${stringResource(R.string.field_cellphone)}: ${it.cellphone.ifBlank { "-" }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${stringResource(R.string.field_phone)}: ${it.phone.ifBlank { "-" }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                listOf(it.zipcode, it.street, it.streetComplement, it.number?.toString(), it.district)
                    .filter { value -> !value.isNullOrBlank() }
                    .joinToString(" ") + ", " + listOf(it.city, it.state, it.country)
                    .filter { value -> !value.isNullOrBlank() }
                    .joinToString(" / "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "${stringResource(R.string.field_email)}: ${it.email.orEmpty().ifBlank { "-" }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (it.note.isNotBlank()) {
                Text(it.note, style = MaterialTheme.typography.bodySmall)
            }
            syncLabel(it.syncStatus)?.let { label ->
                Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
            }
            if (state.client?.contacts?.isNotEmpty() == true) {
                Text(stringResource(R.string.contacts), style = MaterialTheme.typography.titleSmall)
            }
            state.client?.contacts?.forEach { contact ->
                Text(
                    listOf(contact.name, contact.phone, contact.cellphone)
                        .filter { value -> value.isNotBlank() }
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            HorizontalDivider()
            if (showServicesTab) {
                TabRow(selectedTabIndex = activeTab) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { viewModel.selectTab(0) },
                        text = {
                            Text(
                                text = stringResource(R.string.nav_animals),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { viewModel.selectTab(1) },
                        text = {
                            Text(
                                text = stringResource(R.string.payment_detail_services),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            } else {
                Text(stringResource(R.string.nav_animals), style = MaterialTheme.typography.titleSmall)
            }
            if (activeTab == 0) {
                state.animals.forEach { animal ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (canViewAnimals) mod.clickable { onOpenAnimal(animal.localId) } else mod
                            },
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(animal.name, style = MaterialTheme.typography.titleSmall)
                            ageLabel(animal.birthdate)?.let { age ->
                                Text("${stringResource(R.string.age)}: $age", style = MaterialTheme.typography.bodySmall)
                            }
                            syncLabel(animal.syncStatus)?.let { label ->
                                Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (canAddAnimal) {
                    Button(onClick = { onNewAnimal(it.localId) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.animal_new))
                    }
                }
            } else {
                if (!canViewClinical) {
                    Text(
                        text = stringResource(R.string.client_services_clinical_forbidden),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (state.services.isEmpty()) {
                    Text(
                        text = stringResource(R.string.client_services_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.services.forEach { service ->
                        ClientServiceCard(
                            service = service,
                            canOpenAnimal = canViewAnimals,
                            onOpen = { onOpenAnimal(service.animalLocalId) },
                        )
                    }
                }
                // why: acceso directo a los impagos del cliente desde su pestaña Servicios — #14
                // why: el atajo lleva a Cobros, asi que se oculta sin `payment.view_paymentregister`;
                // mostrarlo a un rol sin permiso lo dejaba caer en ForbiddenScreen — #78
                if (canViewPayments) {
                    it.serverId?.let { serverId ->
                        Button(
                            onClick = { onOpenUnpaid(serverId, it.name) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.payment_title))
                        }
                    }
                }
            }
            if (canDelete) {
                TextButton(onClick = viewModel::requestDelete) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    deleteState?.let { check ->
        val count = check.animalCount
        val blocked = count == null || count > 0
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.client_delete_title)) },
            text = {
                Text(
                    when {
                        count == null -> stringResource(R.string.client_delete_verify_error)
                        count > 0 -> pluralStringResource(
                            R.plurals.client_delete_has_animals,
                            count,
                            count,
                        )
                        else -> stringResource(R.string.client_delete_confirm)
                    },
                )
            },
            confirmButton = {
                if (blocked) {
                    TextButton(onClick = viewModel::cancelDelete) {
                        Text(stringResource(R.string.understood))
                    }
                } else {
                    val haptics = LocalHapticFeedback.current
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.confirmDelete(onDeleted)
                        },
                    ) {
                        Text(stringResource(R.string.delete))
                    }
                }
            },
            dismissButton = {
                if (!blocked) {
                    TextButton(onClick = viewModel::cancelDelete) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun ClientServiceCard(
    service: ClientServiceRow,
    canOpenAnimal: Boolean,
    onOpen: () -> Unit,
) {
    val kindLabel = stringResource(timelineKindLabel(service.kind))
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (canOpenAnimal) it.clickable(onClick = onOpen) else it },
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = kindLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (!service.serviceCost.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (service.paid) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                        ) {
                            Text(
                                text = stringResource(
                                    if (service.paid) {
                                        R.string.clinical_badge_paid
                                    } else {
                                        R.string.clinical_badge_unpaid
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (service.paid) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(service.date, style = MaterialTheme.typography.labelMedium)
            }
            Text(service.animalName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(service.title.ifBlank { kindLabel }, style = MaterialTheme.typography.titleSmall)
            val subtitle = buildList {
                service.lot?.takeIf { it.isNotBlank() }?.let {
                    add(stringResource(R.string.client_service_lot, it))
                }
                service.boosterDate?.takeIf { it.isNotBlank() }?.let {
                    add(stringResource(R.string.client_service_booster, it))
                }
            }.joinToString(" · ").ifBlank { service.detail }
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            service.serviceCost?.takeIf { it.isNotBlank() }?.let { cost ->
                Text(
                    text = stringResource(
                        if (service.paid) R.string.clinical_cost_paid else R.string.clinical_cost,
                        PaymentMath.formatGs(cost),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            syncStatusOf(service.syncStatus)?.let { status ->
                syncLabel(status)?.let { label ->
                    Text(
                        text = stringResource(label),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == SyncStatus.FAILED_CONFLICT) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                    )
                }
            }
        }
    }
}

@MedVetPreviews
@Composable
private fun ClientServiceCardPreview() {
    MedVetTheme {
        Surface {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ClientServiceCard(
                    service = ClientServiceRow(
                        kind = "vaccine",
                        localId = "prev-1",
                        animalLocalId = "a-1",
                        animalName = "Luna",
                        date = "2026-12-22",
                        title = "Vacuna antirrábica",
                        lot = "LOT-4821",
                        boosterDate = "2027-12-22",
                        serviceCost = "120000",
                        paid = true,
                    ),
                    canOpenAnimal = true,
                    onOpen = {},
                )
                ClientServiceCard(
                    service = ClientServiceRow(
                        kind = "consultation",
                        localId = "prev-2",
                        animalLocalId = "a-2",
                        animalName = "Toby",
                        date = "2026-12-20",
                        title = "Control general",
                        serviceCost = "180000",
                        paid = false,
                        syncStatus = SyncStatus.PENDING_CREATE.name,
                    ),
                    canOpenAnimal = true,
                    onOpen = {},
                )
            }
        }
    }
}

@Composable
internal fun QuickContactActions(
    phone: String,
    canScheduleAppointment: Boolean,
    onCall: () -> Unit,
    onWhatsApp: () -> Unit,
    onScheduleAppointment: () -> Unit,
) {
    val hasPhone = phoneDigits(phone).isNotEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(onClick = onCall, enabled = hasPhone) {
            Text(stringResource(R.string.action_call))
        }
        OutlinedButton(onClick = onWhatsApp, enabled = hasPhone) {
            Text(stringResource(R.string.action_whatsapp))
        }
        if (canScheduleAppointment) {
            Button(onClick = onScheduleAppointment) {
                Text(stringResource(R.string.action_schedule_appointment))
            }
        }
    }
}

internal fun syncLabel(status: SyncStatus): Int? = when (status) {
    SyncStatus.SYNCED -> null
    SyncStatus.PENDING_CREATE, SyncStatus.PENDING_UPDATE -> R.string.sync_pending
    SyncStatus.FAILED_CONFLICT -> R.string.sync_conflict
}
