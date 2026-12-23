package com.medvet.android.feature.animals

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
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
import com.medvet.android.domain.model.canRetryWrite
import com.medvet.android.feature.clients.QuickContactActions
import com.medvet.android.feature.clients.syncLabel
import com.medvet.android.feature.clinical.AnimalHistorySection
import com.medvet.android.ui.DateField
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.RefreshableContent
import com.medvet.android.ui.Selector
import com.medvet.android.ui.openExternalUri
import com.medvet.android.ui.telUri
import com.medvet.android.ui.whatsAppUri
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

@StringRes
internal fun sexLabelRes(value: String?): Int? = when (value?.trim()?.lowercase()) {
    "male", "m" -> R.string.sex_male
    "female", "f" -> R.string.sex_female
    else -> null
}

@StringRes
internal fun furLabelRes(value: String?): Int? = when (value?.trim()?.lowercase()) {
    "short" -> R.string.fur_short
    "long" -> R.string.fur_long
    else -> null
}

data class AnimalRow(val animal: AnimalEntity, val ownerName: String)

data class AnimalsUiState(
    val rows: List<AnimalRow> = emptyList(),
    val pending: Int = 0,
    val conflicts: List<AnimalEntity> = emptyList(),
    val conflictErrors: Map<String, String> = emptyMap(),
    val query: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnimalsViewModel @Inject constructor(
    private val repository: AnimalRepository,
    clients: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val query = savedStateHandle.getStateFlow("query", "")

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    val uiState: StateFlow<AnimalsUiState> = combine(
        query.flatMapLatest { repository.observe(it) },
        clients.observeAll(),
        repository.observePendingCount(),
        repository.observeFailedOps(),
        query,
    ) { animals, clientList, pending, ops, currentQuery ->
        val names = clientList.associate { it.localId to it.name }
        AnimalsUiState(
            rows = animals.map { AnimalRow(it, names[it.ownerLocalId] ?: "") },
            pending = pending,
            conflicts = animals.filter { it.syncStatus == SyncStatus.FAILED_CONFLICT },
            conflictErrors = ops.associate { it.entityLocalId to it.lastError.orEmpty() },
            query = currentQuery,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnimalsUiState())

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
    val spayNeuter: Boolean = false,
    val spayNeuterDate: String = "",
    val microchip: String = "",
    val isDeceased: Boolean = false,
    val note: String = "",
    val error: String? = null,
    val errorRes: Int? = null,
    val errorField: String? = null,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val dependencyCount: Int? = null,
    val deleteFeedback: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnimalFormViewModel @Inject constructor(
    private val repository: AnimalRepository,
    catalog: CatalogRepository,
    clients: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String? = savedStateHandle["localId"]
    private val initialOwner: String = savedStateHandle["ownerLocalId"] ?: ""
    private val restored = restoreDraft()
    private val _state = MutableStateFlow(
        restored?.copy(dirty = true)
            ?: AnimalFormState(localId = localId, ownerLocalId = initialOwner),
    )
    val uiState: StateFlow<AnimalFormState> = _state

    private val specieId = MutableStateFlow(_state.value.specieId)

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
        if (restored == null && localId != null) {
            viewModelScope.launch {
                repository.get(localId)?.let { animal ->
                    specieId.value = animal.specieId
                    val loaded = AnimalFormState(
                        localId = animal.localId,
                        ownerLocalId = animal.ownerLocalId,
                        specieId = animal.specieId,
                        breedId = animal.breedId,
                        colorId = animal.colorId,
                        name = animal.name,
                        sex = animal.sex,
                        fur = animal.fur,
                        birthdate = animal.birthdate.orEmpty(),
                        spayNeuter = animal.spayNeuter,
                        spayNeuterDate = animal.spayNeuterDate.orEmpty(),
                        microchip = animal.microchip,
                        isDeceased = animal.isDeceased,
                        note = animal.note,
                    )
                    _state.value = loaded
                    persist(loaded)
                }
            }
        }
    }

    fun update(transform: (AnimalFormState) -> AnimalFormState) {
        val current = _state.value
        val next = transform(current)
        val marked = if (next != current) {
            next.copy(dirty = true, error = null, errorRes = null, errorField = null)
        } else {
            current
        }
        _state.value = marked
        persist(marked)
    }

    fun onSpecieChange(id: Int) {
        specieId.value = id
        val next = _state.value.copy(
            specieId = id,
            breedId = null,
            colorId = null,
            dirty = true,
            error = null,
            errorRes = null,
            errorField = null,
        )
        _state.value = next
        persist(next)
    }

    fun onBreedChange(id: Int) {
        // El color se elige dentro de la especie, no de la raza: no se descarta al cambiar de raza.
        update { it.copy(breedId = id) }
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        if (state.saving) return
        val owner = state.ownerLocalId
        val specie = state.specieId
        val breed = state.breedId
        val missing = when {
            owner.isBlank() -> "owner" to R.string.error_animal_owner
            specie == null -> "specie" to R.string.error_animal_specie
            breed == null -> "breed" to R.string.error_animal_breed
            state.name.isBlank() -> "name" to R.string.error_animal_name
            else -> null
        }
        if (missing != null) {
            _state.value = state.copy(
                errorField = missing.first,
                errorRes = missing.second,
                error = null,
            )
            return
        }
        val invalidBirthdate = state.birthdate.isNotBlank() &&
            runCatching { LocalDate.parse(state.birthdate) }.isFailure
        if (invalidBirthdate) {
            _state.value = state.copy(
                errorField = "birthdate",
                errorRes = R.string.error_form_date,
                error = null,
            )
            return
        }
        val invalidSpayDate = state.spayNeuterDate.isNotBlank() &&
            runCatching { LocalDate.parse(state.spayNeuterDate) }.isFailure
        if (invalidSpayDate) {
            _state.value = state.copy(
                errorField = "spayNeuterDate",
                errorRes = R.string.error_form_date,
                error = null,
            )
            return
        }
        viewModelScope.launch {
            _state.value = state.copy(saving = true)
            repository.save(
                AnimalDraft(
                    localId = state.localId,
                    ownerLocalId = owner,
                    specieId = specie!!,
                    breedId = breed!!,
                    colorId = state.colorId,
                    name = state.name,
                    sex = state.sex,
                    fur = state.fur,
                    birthdate = state.birthdate.ifBlank { null },
                    spayNeuter = state.spayNeuter,
                    spayNeuterDate = state.spayNeuterDate.ifBlank { null },
                    microchip = state.microchip,
                    isDeceased = state.isDeceased,
                    note = state.note,
                ),
            )
            _state.value = _state.value.copy(saving = false)
            clearDraft()
            onSaved()
        }
    }

    fun requestDelete() {
        val id = _state.value.localId ?: return
        viewModelScope.launch {
            val animal = repository.get(id)
            if (animal?.serverId == null) {
                _state.value = _state.value.copy(
                    deleteFeedback = "El animal todavía no se sincronizó; no se puede eliminar del servidor.",
                    dependencyCount = null,
                )
                return@launch
            }
            val count = repository.dependencies(id)
            _state.value = if (count == null) {
                _state.value.copy(
                    deleteFeedback = "No se pudo consultar el servidor; reintentá cuando haya conexión.",
                    dependencyCount = null,
                )
            } else {
                _state.value.copy(dependencyCount = count, deleteFeedback = null)
            }
        }
    }

    fun cancelDelete() {
        _state.value = _state.value.copy(dependencyCount = null)
    }

    fun dismissDeleteFeedback() {
        _state.value = _state.value.copy(deleteFeedback = null)
    }

    fun confirmDelete(onDeleted: () -> Unit) {
        val id = _state.value.localId ?: return
        viewModelScope.launch {
            repository.delete(id)
            clearDraft()
            onDeleted()
        }
    }

    private fun restoreDraft(): AnimalFormState? {
        val name = savedStateHandle.get<String>(KEY_NAME) ?: return null
        return AnimalFormState(
            localId = savedStateHandle.get<String>(KEY_LOCAL_ID),
            ownerLocalId = savedStateHandle.get<String>(KEY_OWNER).orEmpty(),
            specieId = savedStateHandle.get<Int>(KEY_SPECIE),
            breedId = savedStateHandle.get<Int>(KEY_BREED),
            colorId = savedStateHandle.get<Int>(KEY_COLOR),
            name = name,
            sex = savedStateHandle.get<String>(KEY_SEX),
            fur = savedStateHandle.get<String>(KEY_FUR),
            birthdate = savedStateHandle.get<String>(KEY_BIRTHDATE).orEmpty(),
            spayNeuter = savedStateHandle.get<Boolean>(KEY_SPAY_NEUTER) ?: false,
            spayNeuterDate = savedStateHandle.get<String>(KEY_SPAY_DATE).orEmpty(),
            microchip = savedStateHandle.get<String>(KEY_MICROCHIP).orEmpty(),
            isDeceased = savedStateHandle.get<Boolean>(KEY_DECEASED) ?: false,
            note = savedStateHandle.get<String>(KEY_NOTE).orEmpty(),
        )
    }

    private fun persist(state: AnimalFormState) {
        savedStateHandle[KEY_LOCAL_ID] = state.localId
        savedStateHandle[KEY_OWNER] = state.ownerLocalId
        savedStateHandle[KEY_SPECIE] = state.specieId
        savedStateHandle[KEY_BREED] = state.breedId
        savedStateHandle[KEY_COLOR] = state.colorId
        savedStateHandle[KEY_NAME] = state.name
        savedStateHandle[KEY_SEX] = state.sex
        savedStateHandle[KEY_FUR] = state.fur
        savedStateHandle[KEY_BIRTHDATE] = state.birthdate
        savedStateHandle[KEY_SPAY_NEUTER] = state.spayNeuter
        savedStateHandle[KEY_SPAY_DATE] = state.spayNeuterDate
        savedStateHandle[KEY_MICROCHIP] = state.microchip
        savedStateHandle[KEY_DECEASED] = state.isDeceased
        savedStateHandle[KEY_NOTE] = state.note
    }

    private fun clearDraft() {
        listOf(
            KEY_NAME, KEY_OWNER, KEY_SPECIE, KEY_BREED, KEY_COLOR, KEY_SEX, KEY_FUR,
            KEY_BIRTHDATE, KEY_SPAY_NEUTER, KEY_SPAY_DATE, KEY_MICROCHIP, KEY_DECEASED, KEY_NOTE,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private companion object {
        const val KEY_LOCAL_ID = "draft_local_id"
        const val KEY_OWNER = "draft_owner"
        const val KEY_SPECIE = "draft_specie"
        const val KEY_BREED = "draft_breed"
        const val KEY_COLOR = "draft_color"
        const val KEY_NAME = "draft_name"
        const val KEY_SEX = "draft_sex"
        const val KEY_FUR = "draft_fur"
        const val KEY_BIRTHDATE = "draft_birthdate"
        const val KEY_SPAY_NEUTER = "draft_spay_neuter"
        const val KEY_SPAY_DATE = "draft_spay_date"
        const val KEY_MICROCHIP = "draft_microchip"
        const val KEY_DECEASED = "draft_deceased"
        const val KEY_NOTE = "draft_note"
    }
}

data class AnimalDetailState(
    val animal: AnimalEntity? = null,
    val owner: ClientEntity? = null,
)

@HiltViewModel
class AnimalDetailViewModel @Inject constructor(
    repository: AnimalRepository,
    clients: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val localId: String = savedStateHandle["localId"] ?: ""

    val uiState: StateFlow<AnimalDetailState> = combine(
        repository.observeOne(localId),
        clients.observeAll(),
    ) { animal, clientList ->
        AnimalDetailState(
            animal = animal,
            owner = animal?.let { current -> clientList.firstOrNull { it.localId == current.ownerLocalId } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnimalDetailState())
}

@Composable
fun AnimalsScreen(
    canAdd: Boolean,
    canChange: Boolean,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    viewModel: AnimalsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val newAnimalDescription = stringResource(R.string.fab_new_animal)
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
            if (state.conflicts.isNotEmpty()) {
                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.sync_conflict),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        state.conflicts.forEach { animal ->
                            val error = state.conflictErrors[animal.localId].orEmpty()
                            Text(
                                text = "${animal.name}: ${error.ifBlank { stringResource(R.string.sync_conflict) }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (canRetry) {
                                TextButton(onClick = { viewModel.retry(animal.localId) }) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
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
            LazyColumn(
                contentPadding = PaddingValues(bottom = if (canAdd) 88.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.rows, key = { it.animal.localId }) { row ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(row.animal.localId) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(row.animal.name, style = MaterialTheme.typography.titleMedium)
                                if (row.animal.isDeceased) DeceasedBadge()
                            }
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
        if (canAdd) {
            FloatingActionButton(
                onClick = onNew,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { Icon(Icons.Default.Add, contentDescription = newAnimalDescription) }
        }
    }
}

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
    val fieldError = state.errorRes?.let { stringResource(it) }
        ?: state.error

    DiscardChangesHandler(dirty = state.dirty, onDiscard = onClose)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Selector(
            label = "${stringResource(R.string.field_owner)} *",
            options = owners.map { it.localId to it.name },
            selectedKey = state.ownerLocalId.takeIf { it.isNotBlank() },
            onSelect = { localId -> viewModel.update { it.copy(ownerLocalId = localId) } },
        )
        if (state.errorField == "owner") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        FormTextField(
            value = state.name,
            onValueChange = { value -> viewModel.update { it.copy(name = value) } },
            label = "${stringResource(R.string.field_full_name)} *",
            imeAction = ImeAction.Next,
            isError = state.errorField == "name",
            supportingText = fieldError.takeIf { state.errorField == "name" },
        )
        Selector(
            label = "${stringResource(R.string.field_specie)} *",
            options = species.map { it.id.toString() to it.name },
            selectedKey = state.specieId?.toString(),
            onSelect = { key -> viewModel.onSpecieChange(key.toInt()) },
        )
        if (state.errorField == "specie") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Selector(
            label = "${stringResource(R.string.field_breed)} *",
            options = breeds.map { it.id.toString() to it.name },
            selectedKey = state.breedId?.toString(),
            onSelect = { key -> viewModel.onBreedChange(key.toInt()) },
        )
        if (state.errorField == "breed") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("short" to R.string.fur_short, "long" to R.string.fur_long).forEach { (value, label) ->
                FilterChip(
                    selected = state.fur == value,
                    onClick = { viewModel.update { it.copy(fur = value) } },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        DateField(
            label = stringResource(R.string.field_birthdate),
            value = state.birthdate,
            onChange = { value -> viewModel.update { it.copy(birthdate = value) } },
            isError = state.errorField == "birthdate",
            supportingText = fieldError.takeIf { state.errorField == "birthdate" },
        )
        FilterChip(
            selected = state.spayNeuter,
            onClick = { viewModel.update { it.copy(spayNeuter = !it.spayNeuter) } },
            label = { Text(stringResource(R.string.field_spay_neuter)) },
        )
        if (state.spayNeuter) {
            DateField(
                label = stringResource(R.string.field_spay_neuter_date),
                value = state.spayNeuterDate,
                onChange = { value -> viewModel.update { it.copy(spayNeuterDate = value) } },
                isError = state.errorField == "spayNeuterDate",
                supportingText = fieldError.takeIf { state.errorField == "spayNeuterDate" },
            )
        }
        FilterChip(
            selected = state.isDeceased,
            onClick = { viewModel.update { it.copy(isDeceased = !it.isDeceased) } },
            label = { Text(stringResource(R.string.field_deceased)) },
        )
        FormTextField(
            value = state.microchip,
            onValueChange = { value -> viewModel.update { it.copy(microchip = value) } },
            label = stringResource(R.string.field_microchip),
        )
        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> viewModel.update { it.copy(note = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        if (fieldError != null && state.errorField == null) {
            Text(text = fieldError, color = MaterialTheme.colorScheme.error)
        }
        state.deleteFeedback?.let { feedback ->
            Text(text = feedback, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = viewModel::dismissDeleteFeedback) {
                Text(stringResource(R.string.cancel))
            }
        }

        Button(
            onClick = { viewModel.save(onClose) },
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.saving) R.string.form_saving else R.string.save))
        }

        if (canDelete && state.localId != null) {
            TextButton(onClick = viewModel::requestDelete) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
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
                        Text(stringResource(R.string.understood))
                    }
                }
            },
            dismissButton = {
                if (count == 0) {
                    TextButton(onClick = viewModel::cancelDelete) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            },
        )
    }
}

@Composable
internal fun DeceasedBadge() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = stringResource(R.string.animal_deceased),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun AnimalDetailScreen(
    canEdit: Boolean,
    canAddConsultation: Boolean,
    canAddVaccine: Boolean,
    canAddExam: Boolean,
    canViewBoosters: Boolean,
    canScheduleAppointment: Boolean,
    canViewDocuments: Boolean,
    onOpenDocuments: (Int, String) -> Unit,
    onEdit: (String) -> Unit,
    onScheduleAppointment: (String?, String) -> Unit,
    onClose: () -> Unit,
    onNewConsultation: (String) -> Unit,
    onNewVaccine: (String) -> Unit,
    onNewExam: (String) -> Unit,
    onOpenBoosters: () -> Unit,
    viewModel: AnimalDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val current = state.animal
    val owner = state.owner
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (current == null) {
            Text(stringResource(R.string.empty_list))
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = current.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (current.isDeceased) DeceasedBadge()
                }
                if (canEdit) {
                    TextButton(
                        onClick = { onEdit(current.localId) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.users_edit))
                    }
                }
            }
            val ownerPhone = owner?.let { it.cellphone.ifBlank { it.phone } }.orEmpty()
            QuickContactActions(
                phone = ownerPhone,
                canScheduleAppointment = canScheduleAppointment,
                onCall = { telUri(ownerPhone)?.let { uri -> openExternalUri(context, uri) } },
                onWhatsApp = { whatsAppUri(ownerPhone)?.let { uri -> openExternalUri(context, uri) } },
                onScheduleAppointment = { onScheduleAppointment(owner?.localId, current.localId) },
            )
            if (canViewDocuments) {
                current.serverId?.let { serverId ->
                    Button(
                        onClick = { onOpenDocuments(serverId, current.name) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.nav_documents))
                    }
                }
            }
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = {
                        Text(
                            text = stringResource(R.string.clinical_tab_data),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = {
                        Text(
                            text = stringResource(R.string.clinical_tab_history),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            if (tab == 0) {
                ageLabel(current.birthdate)?.let { age ->
                    Text("${stringResource(R.string.age)}: $age", style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
                listOfNotNull(
                    current.birthdate?.let { stringResource(R.string.animal_detail_birthdate, it) },
                    current.sex?.let { value ->
                        val label = stringResource(sexLabelRes(value) ?: R.string.animal_detail_unknown)
                        stringResource(R.string.animal_detail_sex, label)
                    },
                    current.fur?.let { value ->
                        val label = stringResource(furLabelRes(value) ?: R.string.animal_detail_unknown)
                        stringResource(R.string.animal_detail_fur, label)
                    },
                    stringResource(R.string.animal_detail_microchip, current.microchip.ifBlank { "-" }),
                    if (current.spayNeuter) {
                        current.spayNeuterDate?.let {
                            stringResource(R.string.animal_detail_neutered_date, it)
                        } ?: stringResource(R.string.animal_detail_neutered)
                    } else {
                        null
                    },
                ).forEach { line -> Text(line, style = MaterialTheme.typography.bodyMedium) }
                if (current.note.isNotBlank()) {
                    Text(stringResource(R.string.animal_detail_note, current.note), style = MaterialTheme.typography.bodySmall)
                }
                syncLabel(current.syncStatus)?.let { label ->
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                }
            } else {
                AnimalHistorySection(
                    animalLocalId = current.localId,
                    canAddConsultation = canAddConsultation,
                    canAddVaccine = canAddVaccine,
                    canAddExam = canAddExam,
                    canViewBoosters = canViewBoosters,
                    onNewConsultation = { onNewConsultation(current.localId) },
                    onNewVaccine = { onNewVaccine(current.localId) },
                    onNewExam = { onNewExam(current.localId) },
                    onOpenBoosters = onOpenBoosters,
                )
            }
        }
    }
}
