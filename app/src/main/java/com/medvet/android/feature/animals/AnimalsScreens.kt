package com.medvet.android.feature.animals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.medvet.android.data.local.AnimalEntity
import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.ClientEntity
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.SpecieEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.repository.AnimalDraft
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.CatalogRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.feature.clients.syncLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.Period
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

fun ageLabel(birthdate: String?): String? {
    val date = birthdate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val period = Period.between(date, LocalDate.now())
    return "${period.years}a ${period.months}m"
}

data class AnimalRow(val animal: AnimalEntity, val ownerName: String)

data class AnimalsUiState(
    val rows: List<AnimalRow> = emptyList(),
    val pending: Int = 0,
    val conflicts: List<AnimalEntity> = emptyList(),
    val query: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnimalsViewModel @Inject constructor(
    repository: AnimalRepository,
    clients: ClientRepository,
) : ViewModel() {
    private val query = MutableStateFlow("")

    val uiState: StateFlow<AnimalsUiState> = combine(
        query.flatMapLatest { repository.observe(it) },
        clients.observeAll(),
        repository.observePendingCount(),
        query,
    ) { animals, clientList, pending, currentQuery ->
        val names = clientList.associate { it.localId to it.name }
        AnimalsUiState(
            rows = animals.map { AnimalRow(it, names[it.ownerLocalId] ?: "") },
            pending = pending,
            conflicts = animals.filter { it.syncStatus == SyncStatus.FAILED_CONFLICT },
            query = currentQuery,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnimalsUiState())

    fun onQueryChange(value: String) {
        query.value = value
    }
}

data class AnimalFormState(
    val localId: String? = null,
    val ownerLocalId: String = "",
    val specieId: Int? = null,
    val breedId: Int? = null,
    val colorId: Int? = null,
    val name: String = "",
    val sex: String? = null,
    val fur: String? = null,
    val birthdate: String = "",
    val microchip: String = "",
    val spayNeuter: Boolean = false,
    val note: String = "",
    val error: String? = null,
    val dependencyCount: Int? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnimalFormViewModel @Inject constructor(
    private val repository: AnimalRepository,
    catalog: CatalogRepository,
    clients: ClientRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String? = savedStateHandle["localId"]
    private val initialOwner: String = savedStateHandle["ownerLocalId"] ?: ""

    private val _state = MutableStateFlow(AnimalFormState(localId = localId, ownerLocalId = initialOwner))
    val uiState: StateFlow<AnimalFormState> = _state

    private val specieId = MutableStateFlow<Int?>(null)

    val species: StateFlow<List<SpecieEntity>> =
        catalog.species().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val breeds: StateFlow<List<BreedEntity>> = specieId
        .flatMapLatest { id -> if (id == null) MutableStateFlow(emptyList()) else catalog.breeds(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val colors: StateFlow<List<ColorEntity>> = specieId
        .flatMapLatest { id -> if (id == null) MutableStateFlow(emptyList()) else catalog.colors(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val owners: StateFlow<List<ClientEntity>> =
        clients.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        localId?.let { id ->
            viewModelScope.launch {
                repository.get(id)?.let { animal ->
                    specieId.value = animal.specieId
                    _state.value = AnimalFormState(
                        localId = animal.localId,
                        ownerLocalId = animal.ownerLocalId,
                        specieId = animal.specieId,
                        breedId = animal.breedId,
                        colorId = animal.colorId,
                        name = animal.name,
                        sex = animal.sex,
                        fur = animal.fur,
                        birthdate = animal.birthdate.orEmpty(),
                        microchip = animal.microchip,
                        spayNeuter = animal.spayNeuter,
                        note = animal.note,
                    )
                }
            }
        }
    }

    fun update(transform: (AnimalFormState) -> AnimalFormState) {
        _state.value = transform(_state.value)
    }

    fun onSpecieChange(id: Int) {
        specieId.value = id
        _state.value = _state.value.copy(specieId = id, breedId = null, colorId = null)
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        val owner = state.ownerLocalId
        val specie = state.specieId
        val breed = state.breedId
        if (owner.isBlank() || specie == null || breed == null || state.name.isBlank()) {
            _state.value = state.copy(error = "Completá propietario, especie, raza y nombre.")
            return
        }
        if (state.birthdate.isNotBlank() && runCatching {
                LocalDate.parse(state.birthdate)
            }.isFailure
        ) {
            _state.value = state.copy(error = "Fecha de nacimiento inválida (AAAA-MM-DD).")
            return
        }
        viewModelScope.launch {
            repository.save(
                AnimalDraft(
                    localId = state.localId,
                    ownerLocalId = owner,
                    specieId = specie,
                    breedId = breed,
                    colorId = state.colorId,
                    name = state.name,
                    sex = state.sex,
                    fur = state.fur,
                    birthdate = state.birthdate.ifBlank { null },
                    spayNeuter = state.spayNeuter,
                    microchip = state.microchip,
                    note = state.note,
                ),
            )
            onSaved()
        }
    }

    fun requestDelete() {
        val id = _state.value.localId ?: return
        viewModelScope.launch {
            val count = repository.dependencies(id)
            _state.value = _state.value.copy(dependencyCount = count)
        }
    }

    fun cancelDelete() {
        _state.value = _state.value.copy(dependencyCount = null)
    }

    fun confirmDelete(onDeleted: () -> Unit) {
        val id = _state.value.localId ?: return
        viewModelScope.launch {
            repository.delete(id)
            onDeleted()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimalsScreen(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    viewModel: AnimalsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_animals)) }) },
        floatingActionButton = { FloatingActionButton(onClick = onNew) { Text("+") } },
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
            if (state.conflicts.isNotEmpty()) {
                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.sync_conflict),
                            color = MaterialTheme.colorScheme.error,
                        )
                        state.conflicts.forEach { animal ->
                            Text("${animal.name} · ${animal.microchip}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (state.pending > 0) {
                Text(
                    text = "${stringResource(R.string.sync_pending)}: ${state.pending}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (state.rows.isEmpty()) {
                Text(stringResource(R.string.empty_list))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.rows, key = { it.animal.localId }) { row ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(row.animal.localId) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(row.animal.name, style = MaterialTheme.typography.titleMedium)
                            val age = ageLabel(row.animal.birthdate)
                            Text(
                                listOf(row.ownerName, age ?: "")
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            syncLabel(row.animal.syncStatus)?.let { label ->
                                Text(
                                    stringResource(label),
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

@Composable
private fun Selector(
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String?,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selectedName = options.firstOrNull { it.first == selectedKey }?.second ?: "-"

    Box {
        TextButton(onClick = { open = true }) { Text("$label: $selectedName") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        onSelect(key)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimalFormScreen(
    canDelete: Boolean,
    onClose: () -> Unit,
    viewModel: AnimalFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val species by viewModel.species.collectAsStateWithLifecycle()
    val breeds by viewModel.breeds.collectAsStateWithLifecycle()
    val colors by viewModel.colors.collectAsStateWithLifecycle()
    val owners by viewModel.owners.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (state.localId == null) R.string.animal_new else R.string.animal_edit,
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
            Selector(
                label = stringResource(R.string.field_owner),
                options = owners.map { it.localId to it.name },
                selectedKey = state.ownerLocalId,
                onSelect = { localId -> viewModel.update { it.copy(ownerLocalId = localId) } },
            )
            OutlinedTextField(
                value = state.name,
                onValueChange = { value -> viewModel.update { it.copy(name = value) } },
                label = { Text(stringResource(R.string.field_full_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Selector(
                label = stringResource(R.string.field_specie),
                options = species.map { it.id.toString() to it.name },
                selectedKey = state.specieId?.toString(),
                onSelect = { key -> viewModel.onSpecieChange(key.toInt()) },
            )
            Selector(
                label = stringResource(R.string.field_breed),
                options = breeds.map { it.id.toString() to it.name },
                selectedKey = state.breedId?.toString(),
                onSelect = { key ->
                    viewModel.update { it.copy(breedId = key.toInt(), colorId = null) }
                },
            )
            Selector(
                label = stringResource(R.string.field_color),
                options = colors.map { it.id.toString() to it.name },
                selectedKey = state.colorId?.toString(),
                onSelect = { key -> viewModel.update { it.copy(colorId = key.toInt()) } },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("male" to R.string.sex_male, "female" to R.string.sex_female).forEach { (value, label) ->
                    FilterChip(
                        selected = state.sex == value,
                        onClick = { viewModel.update { it.copy(sex = value) } },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            OutlinedTextField(
                value = state.birthdate,
                onValueChange = { value -> viewModel.update { it.copy(birthdate = value) } },
                label = { Text(stringResource(R.string.field_birthdate)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.microchip,
                onValueChange = { value -> viewModel.update { it.copy(microchip = value) } },
                label = { Text(stringResource(R.string.field_microchip)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.note,
                onValueChange = { value -> viewModel.update { it.copy(note = value) } },
                label = { Text(stringResource(R.string.field_note)) },
                modifier = Modifier.fillMaxWidth(),
            )

            state.error?.let {
                Text(text = it, color = MaterialTheme.colorScheme.error)
            }

            Button(onClick = { viewModel.save(onClose) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save))
            }

            if (canDelete && state.localId != null) {
                TextButton(onClick = viewModel::requestDelete) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    state.dependencyCount?.let { count ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.animal_delete_confirm)) },
            text = {
                Text(
                    if (count > 0) {
                        stringResource(R.string.dependencies, count)
                    } else {
                        stringResource(R.string.delete)
                    },
                )
            },
            confirmButton = {
                if (count == 0) {
                    Button(onClick = { viewModel.confirmDelete(onClose) }) {
                        Text(stringResource(R.string.delete))
                    }
                } else {
                    TextButton(onClick = viewModel::cancelDelete) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDelete) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
