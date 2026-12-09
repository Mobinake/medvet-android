package com.medvet.android.feature.clients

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.ClientContactEntity
import com.medvet.android.data.local.ClientWithContacts
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.ClientDraft
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.data.repository.ContactDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ClientsUiState(
    val clients: List<ClientWithContacts> = emptyList(),
    val pending: Int = 0,
    val query: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientsViewModel @Inject constructor(private val repository: ClientRepository) : ViewModel() {
    private val query = MutableStateFlow("")

    val uiState: StateFlow<ClientsUiState> = combine(
        query.flatMapLatest { repository.observe(it) },
        repository.observePendingCount(),
        query,
    ) { clients, pending, currentQuery ->
        ClientsUiState(clients = clients, pending = pending, query = currentQuery)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClientsUiState())

    fun onQueryChange(value: String) {
        query.value = value
    }
}

data class ClientFormState(
    val localId: String? = null,
    val name: String = "",
    val cedula: String = "",
    val email: String = "",
    val phone: String = "",
    val cellphone: String = "",
    val city: String = "",
    val note: String = "",
    val contacts: List<ContactDraft> = emptyList(),
    val duplicateWarning: Boolean = false,
    val saving: Boolean = false,
)

@HiltViewModel
class ClientFormViewModel @Inject constructor(
    private val repository: ClientRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String? = savedStateHandle["localId"]

    private val _uiState = MutableStateFlow(ClientFormState(localId = localId))
    val uiState: StateFlow<ClientFormState> = _uiState

    init {
        localId?.let { id ->
            viewModelScope.launch {
                repository.observeOne(id).first()?.let { stored ->
                    _uiState.value = ClientFormState(
                        localId = stored.client.localId,
                        name = stored.client.name,
                        cedula = stored.client.cedula,
                        email = stored.client.email.orEmpty(),
                        phone = stored.client.phone,
                        cellphone = stored.client.cellphone,
                        city = stored.client.city,
                        note = stored.client.note,
                        contacts = stored.contacts.map {
                            ContactDraft(it.name, it.phone, it.cellphone)
                        },
                    )
                }
            }
        }
    }

    fun update(transform: (ClientFormState) -> ClientFormState) {
        _uiState.value = transform(_uiState.value)
    }

    fun save(onSaved: (String) -> Unit) {
        val state = _uiState.value
        if (state.name.isBlank()) return
        viewModelScope.launch {
            _uiState.value = state.copy(saving = true)
            val id = repository.save(
                ClientDraft(
                    localId = state.localId,
                    name = state.name,
                    cedula = state.cedula,
                    email = state.email,
                    phone = state.phone,
                    cellphone = state.cellphone,
                    city = state.city,
                    note = state.note,
                    contacts = state.contacts,
                ),
            )
            val duplicated = repository.hasDuplicateName(state.name, id)
            _uiState.value = _uiState.value.copy(saving = false, duplicateWarning = duplicated)
            onSaved(id)
        }
    }
}

data class ClientDetailState(
    val client: ClientWithContacts? = null,
    val animals: List<com.medvet.android.data.local.AnimalEntity> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ClientDetailViewModel @Inject constructor(
    private val clients: ClientRepository,
    animals: AnimalRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String = savedStateHandle["localId"] ?: ""

    val uiState: StateFlow<ClientDetailState> = combine(
        clients.observeOne(localId),
        animals.observeByOwner(localId),
    ) { client, animalList -> ClientDetailState(client, animalList) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClientDetailState())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientsScreen(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    viewModel: ClientsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_clients)) }) },
        floatingActionButton = {
            FloatingActionButton(onClick = onNew) { Text("+") }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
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
            if (state.clients.isEmpty()) {
                Text(stringResource(R.string.empty_list))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.clients, key = { it.client.localId }) { item ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(item.client.localId) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(item.client.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOf(item.client.cedula, item.client.city)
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientFormScreen(
    onDone: () -> Unit,
    viewModel: ClientFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (state.localId == null) R.string.client_new else R.string.client_edit,
                        ),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.name,
                onValueChange = { value -> viewModel.update { it.copy(name = value) } },
                label = { Text(stringResource(R.string.field_full_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.cedula,
                onValueChange = { value -> viewModel.update { it.copy(cedula = value) } },
                label = { Text(stringResource(R.string.field_cedula)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.phone,
                onValueChange = { value -> viewModel.update { it.copy(phone = value) } },
                label = { Text(stringResource(R.string.field_phone)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.email,
                onValueChange = { value -> viewModel.update { it.copy(email = value) } },
                label = { Text(stringResource(R.string.field_email)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.city,
                onValueChange = { value -> viewModel.update { it.copy(city = value) } },
                label = { Text(stringResource(R.string.field_city)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.note,
                onValueChange = { value -> viewModel.update { it.copy(note = value) } },
                label = { Text(stringResource(R.string.field_note)) },
                modifier = Modifier.fillMaxWidth(),
            )

            Text(stringResource(R.string.contacts), style = MaterialTheme.typography.titleSmall)
            state.contacts.forEachIndexed { index, contact ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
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
                        label = { Text(stringResource(R.string.field_full_name)) },
                        modifier = Modifier.weight(1f),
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
            TextButton(
                onClick = { viewModel.update { it.copy(contacts = it.contacts + ContactDraft()) } },
            ) {
                Text(stringResource(R.string.contact_add))
            }

            if (state.duplicateWarning) {
                Text(
                    text = stringResource(R.string.duplicate_name_warning),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Button(
                onClick = { viewModel.save { onDone() } },
                enabled = !state.saving && state.name.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientDetailScreen(
    onEdit: (String) -> Unit,
    onNewAnimal: (String) -> Unit,
    viewModel: ClientDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val client = state.client?.client

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(client?.name ?: stringResource(R.string.nav_clients)) },
                actions = {
                    if (client != null) {
                        TextButton(onClick = { onEdit(client.localId) }) {
                            Text(stringResource(R.string.users_edit))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            client?.let {
                Text("@${it.cedula.ifBlank { "-" }}", style = MaterialTheme.typography.bodyMedium)
                Text(it.city, style = MaterialTheme.typography.bodyMedium)
                syncLabel(it.syncStatus)?.let { label ->
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider()
                Text(stringResource(R.string.nav_animals), style = MaterialTheme.typography.titleMedium)
                state.animals.forEach { animal ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(animal.name, style = MaterialTheme.typography.titleSmall)
                            syncLabel(animal.syncStatus)?.let { label ->
                                Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Button(
                    onClick = { onNewAnimal(it.localId) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.animal_new))
                }
            }
        }
    }
}

internal fun syncLabel(status: SyncStatus): Int? = when (status) {
    SyncStatus.SYNCED -> null
    SyncStatus.PENDING_CREATE, SyncStatus.PENDING_UPDATE -> R.string.sync_pending
    SyncStatus.FAILED_CONFLICT -> R.string.sync_conflict
}
