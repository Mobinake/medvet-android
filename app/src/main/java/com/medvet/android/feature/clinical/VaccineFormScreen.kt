package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.VaccineTypeEntity
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.BOOSTER_CUSTOM
import com.medvet.android.data.repository.BOOSTER_FREQUENCIES
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.VaccineDraft
import com.medvet.android.data.repository.boosterDate
import com.medvet.android.ui.DateField
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.Selector
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VaccineFormState(
    val animalLocalId: String = "",
    val specieId: Int? = null,
    val vaccineTypeId: Int? = null,
    val date: String = LocalDate.now().toString(),
    val lot: String = "",
    val boosterFrequency: String = BOOSTER_CUSTOM,
    val booster: String = "",
    val note: String = "",
    val error: String? = null,
    val errorRes: Int? = null,
    val errorField: String? = null,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val saved: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VaccineFormViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    catalog: ClinicalCatalogRepository,
    animals: AnimalRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        restoreDraft()?.copy(dirty = true)
            ?: VaccineFormState(animalLocalId = savedStateHandle[KEY_ANIMAL] ?: ""),
    )
    val uiState: StateFlow<VaccineFormState> = _state

    private val specieId = MutableStateFlow<Int?>(null)

    val types: StateFlow<List<VaccineTypeEntity>> = specieId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else catalog.vaccineTypes(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val animal = animals.get(_state.value.animalLocalId) ?: return@launch
            specieId.value = animal.specieId
            _state.value = _state.value.copy(specieId = animal.specieId)
        }
    }

    fun update(transform: (VaccineFormState) -> VaccineFormState) {
        val current = _state.value
        val next = transform(current)
        val marked = if (next != current) {
            next.copy(
                dirty = true,
                error = null,
                errorRes = null,
                errorField = null,
            )
        } else {
            current
        }
        _state.value = marked
        persist(marked)
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        if (state.saving) return
        val type = state.vaccineTypeId
        if (type == null) {
            _state.value = state.copy(
                error = ERROR_TYPE,
                errorRes = R.string.error_form_vaccine_type,
                errorField = "type",
            )
            return
        }
        if (runCatching { LocalDate.parse(state.date) }.isFailure) {
            _state.value = state.copy(
                error = ERROR_DATE,
                errorRes = R.string.error_form_date,
                errorField = "date",
            )
            return
        }
        if (state.boosterFrequency == BOOSTER_CUSTOM && state.booster.isNotBlank() &&
            runCatching { LocalDate.parse(state.booster) }.isFailure
        ) {
            _state.value = state.copy(
                error = ERROR_BOOSTER,
                errorRes = R.string.error_form_vaccine_booster,
                errorField = "booster",
            )
            return
        }
        viewModelScope.launch {
            _state.value = state.copy(saving = true)
            val result = repository.saveVaccine(
                VaccineDraft(
                    animalLocalId = state.animalLocalId,
                    vaccineTypeId = type,
                    date = state.date,
                    lot = state.lot,
                    boosterFrequency = state.boosterFrequency,
                    booster = state.booster.ifBlank { null },
                    note = state.note,
                ),
            )
            val failure = result.exceptionOrNull()
            if (failure != null) {
                _state.value = _state.value.copy(
                    saving = false,
                    error = failure.message,
                    errorRes = null,
                    errorField = null,
                )
                return@launch
            }
            _state.value = _state.value.copy(saved = true, saving = false)
            clearDraft()
            onSaved()
        }
    }

    /** why: el borrador debe sobrevivir la muerte del proceso — #49 */
    private fun restoreDraft(): VaccineFormState? {
        if (!savedStateHandle.contains(KEY_DATE)) return null
        return VaccineFormState(
            animalLocalId = savedStateHandle[KEY_ANIMAL] ?: "",
            vaccineTypeId = savedStateHandle.get<Int>(KEY_TYPE),
            date = savedStateHandle.get<String>(KEY_DATE).orEmpty().ifBlank { LocalDate.now().toString() },
            lot = savedStateHandle.get<String>(KEY_LOT).orEmpty(),
            boosterFrequency = savedStateHandle.get<String>(KEY_FREQUENCY) ?: BOOSTER_CUSTOM,
            booster = savedStateHandle.get<String>(KEY_BOOSTER).orEmpty(),
            note = savedStateHandle.get<String>(KEY_NOTE).orEmpty(),
        )
    }

    private fun persist(state: VaccineFormState) {
        savedStateHandle[KEY_TYPE] = state.vaccineTypeId
        savedStateHandle[KEY_DATE] = state.date
        savedStateHandle[KEY_LOT] = state.lot
        savedStateHandle[KEY_FREQUENCY] = state.boosterFrequency
        savedStateHandle[KEY_BOOSTER] = state.booster
        savedStateHandle[KEY_NOTE] = state.note
    }

    private fun clearDraft() {
        listOf(KEY_TYPE, KEY_DATE, KEY_LOT, KEY_FREQUENCY, KEY_BOOSTER, KEY_NOTE)
            .forEach { savedStateHandle.remove<Any>(it) }
    }

    private companion object {
        const val KEY_ANIMAL = "animalLocalId"
        const val KEY_TYPE = "draft_vaccine_type"
        const val KEY_DATE = "draft_vaccine_date"
        const val KEY_LOT = "draft_vaccine_lot"
        const val KEY_FREQUENCY = "draft_vaccine_frequency"
        const val KEY_BOOSTER = "draft_vaccine_booster"
        const val KEY_NOTE = "draft_vaccine_note"
        const val ERROR_TYPE = "Elegí el tipo de vacuna."
        const val ERROR_DATE = "Fecha inválida (AAAA-MM-DD)."
        const val ERROR_BOOSTER = "Fecha de refuerzo inválida (AAAA-MM-DD)."
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaccineFormScreen(
    onDone: () -> Unit,
    viewModel: VaccineFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val types by viewModel.types.collectAsStateWithLifecycle()
    val preview = if (state.boosterFrequency == BOOSTER_CUSTOM) {
        state.booster.ifBlank { null }
    } else {
        boosterDate(state.date, state.boosterFrequency)
    }
    val fieldError = state.errorRes?.let { stringResource(it) } ?: state.error

    DiscardChangesHandler(dirty = state.dirty, onDiscard = onDone)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.clinical_new_vaccine), style = MaterialTheme.typography.titleLarge)
        Selector(
            label = "${stringResource(R.string.clinical_vaccine_type)} *",
            options = types.map { it.id.toString() to it.name },
            selectedKey = state.vaccineTypeId?.toString(),
            onSelect = { key -> viewModel.update { it.copy(vaccineTypeId = key.toInt()) } },
        )
        if (state.errorField == "type") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (types.isEmpty()) {
            Text(stringResource(R.string.clinical_vaccine_types_empty), style = MaterialTheme.typography.bodySmall)
        }
        DateField(
            label = stringResource(R.string.field_date),
            value = state.date,
            onChange = { value -> viewModel.update { it.copy(date = value) } },
            isError = state.errorField == "date",
            supportingText = fieldError.takeIf { state.errorField == "date" },
        )
        FormTextField(
            value = state.lot,
            onValueChange = { value -> viewModel.update { it.copy(lot = value) } },
            label = stringResource(R.string.clinical_lot),
            imeAction = ImeAction.Next,
        )
        Text(stringResource(R.string.clinical_booster_frequency))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BOOSTER_FREQUENCIES.forEach { frequency ->
                FilterChip(
                    selected = state.boosterFrequency == frequency,
                    onClick = { viewModel.update { it.copy(boosterFrequency = frequency) } },
                    label = { Text(boosterLabel(frequency)) },
                )
            }
        }
        if (state.boosterFrequency == BOOSTER_CUSTOM) {
            DateField(
                label = stringResource(R.string.clinical_booster_custom),
                value = state.booster,
                onChange = { value -> viewModel.update { it.copy(booster = value) } },
                isError = state.errorField == "booster",
                supportingText = fieldError.takeIf { state.errorField == "booster" },
            )
        } else {
            preview?.let { date ->
                Text(
                    stringResource(R.string.clinical_booster_preview, date),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> viewModel.update { it.copy(note = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        if (fieldError != null && state.errorField == null) {
            Text(fieldError, color = MaterialTheme.colorScheme.error)
        }

        Button(
            onClick = { viewModel.save(onDone) },
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.saving) R.string.form_saving else R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
internal fun boosterLabel(frequency: String): String = when (frequency) {
    "15d" -> stringResource(R.string.clinical_booster_15d)
    "30d" -> stringResource(R.string.clinical_booster_30d)
    "1y" -> stringResource(R.string.clinical_booster_1y)
    "daily" -> stringResource(R.string.clinical_booster_daily)
    else -> stringResource(R.string.clinical_booster_custom_short)
}
