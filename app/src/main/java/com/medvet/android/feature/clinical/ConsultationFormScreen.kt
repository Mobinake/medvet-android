package com.medvet.android.feature.clinical

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ConsultationDraft
import com.medvet.android.ui.DateField
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.Selector
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ConsultationFormState(
    val animalLocalId: String = "",
    val appointmentLocalId: String? = null,
    val consultationTypeId: Int? = null,
    val date: String = LocalDate.now().toString(),
    val title: String = "",
    val temperature: String = "",
    val bodyweight: String = "",
    val bodyCondition: String = "0",
    val hydration: String = "",
    val mucousMembrane: String = "",
    val palpableThyroid: String = "",
    val palpableThyroidNote: String = "",
    val auscultation: String = "",
    val auscultationNote: String = "",
    val abdominalPalpation: String = "",
    val abdominalPalpationNote: String = "",
    val additionalFindings: String = "",
    val indications: String = "",
    val error: String? = null,
    val errorRes: Int? = null,
    val errorField: String? = null,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val saved: Boolean = false,
    val fromAppointment: Boolean = false,
)

@HiltViewModel
class ConsultationFormViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    catalog: ClinicalCatalogRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val appointmentLocalId: String? = savedStateHandle[KEY_APPOINTMENT]
    private val _state = MutableStateFlow(
        restoreDraft()?.copy(dirty = true) ?: ConsultationFormState(
            animalLocalId = savedStateHandle[KEY_ANIMAL] ?: "",
            appointmentLocalId = appointmentLocalId,
            fromAppointment = appointmentLocalId != null,
        ),
    )
    val uiState: StateFlow<ConsultationFormState> = _state

    val types: StateFlow<List<ConsultationTypeEntity>> = catalog.consultationTypes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun update(transform: (ConsultationFormState) -> ConsultationFormState) {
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
        val type = state.consultationTypeId
        if (type == null) {
            _state.value = state.copy(
                error = ERROR_TYPE,
                errorRes = R.string.error_form_consultation_type,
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
        val temperature = parseAmount(state.temperature)
        if (state.temperature.isNotBlank() && (temperature == null || temperature !in 20.0..45.0)) {
            _state.value = state.copy(
                error = ERROR_TEMPERATURE,
                errorRes = R.string.error_form_temperature,
                errorField = "temperature",
            )
            return
        }
        val weight = parseAmount(state.bodyweight)
        if (state.bodyweight.isNotBlank() && (weight == null || weight !in 0.01..999.0)) {
            _state.value = state.copy(
                error = ERROR_WEIGHT,
                errorRes = R.string.error_form_weight,
                errorField = "weight",
            )
            return
        }
        viewModelScope.launch {
            _state.value = state.copy(saving = true)
            val result = repository.saveConsultation(
                ConsultationDraft(
                    animalLocalId = state.animalLocalId,
                    consultationTypeId = type,
                    date = state.date,
                    title = state.title,
                    temperature = state.temperature.ifBlank { null }?.let { formatAmount(it) },
                    bodyweight = state.bodyweight.ifBlank { null }?.let { formatAmount(it) },
                    bodyCondition = state.bodyCondition,
                    hydration = state.hydration,
                    mucousMembrane = state.mucousMembrane,
                    palpableThyroid = state.palpableThyroid,
                    palpableThyroidNote = state.palpableThyroidNote,
                    auscultation = state.auscultation,
                    auscultationNote = state.auscultationNote,
                    abdominalPalpation = state.abdominalPalpation,
                    abdominalPalpationNote = state.abdominalPalpationNote,
                    additionalFindings = state.additionalFindings,
                    indications = state.indications,
                    appointmentLocalId = state.appointmentLocalId,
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
            // why: la consulta se crea con appointment_id y el servidor enlaza la cita y la marca
            // attended en la misma transaccion; transicionar antes provocaba el 409
            // APPOINTMENT_REQUIRES_CONSULTATION — #48
            _state.value = _state.value.copy(saved = true, saving = false)
            clearDraft()
            onSaved()
        }
    }

    /** why: el borrador debe sobrevivir la muerte del proceso — #49 */
    private fun restoreDraft(): ConsultationFormState? {
        if (!savedStateHandle.contains(KEY_DATE)) return null
        return ConsultationFormState(
            animalLocalId = savedStateHandle[KEY_ANIMAL] ?: "",
            appointmentLocalId = appointmentLocalId,
            fromAppointment = appointmentLocalId != null,
            consultationTypeId = savedStateHandle.get<Int>(KEY_TYPE),
            date = savedStateHandle.get<String>(KEY_DATE).orEmpty().ifBlank { LocalDate.now().toString() },
            title = savedStateHandle.get<String>(KEY_TITLE).orEmpty(),
            temperature = savedStateHandle.get<String>(KEY_TEMPERATURE).orEmpty(),
            bodyweight = savedStateHandle.get<String>(KEY_WEIGHT).orEmpty(),
            bodyCondition = savedStateHandle.get<String>(KEY_BODY_CONDITION) ?: "0",
            hydration = savedStateHandle.get<String>(KEY_HYDRATION).orEmpty(),
            mucousMembrane = savedStateHandle.get<String>(KEY_MUCOUS).orEmpty(),
            palpableThyroid = savedStateHandle.get<String>(KEY_THYROID).orEmpty(),
            palpableThyroidNote = savedStateHandle.get<String>(KEY_THYROID_NOTE).orEmpty(),
            auscultation = savedStateHandle.get<String>(KEY_AUSCULTATION).orEmpty(),
            auscultationNote = savedStateHandle.get<String>(KEY_AUSCULTATION_NOTE).orEmpty(),
            abdominalPalpation = savedStateHandle.get<String>(KEY_ABDOMINAL).orEmpty(),
            abdominalPalpationNote = savedStateHandle.get<String>(KEY_ABDOMINAL_NOTE).orEmpty(),
            additionalFindings = savedStateHandle.get<String>(KEY_FINDINGS).orEmpty(),
            indications = savedStateHandle.get<String>(KEY_INDICATIONS).orEmpty(),
        )
    }

    private fun persist(state: ConsultationFormState) {
        savedStateHandle[KEY_TYPE] = state.consultationTypeId
        savedStateHandle[KEY_DATE] = state.date
        savedStateHandle[KEY_TITLE] = state.title
        savedStateHandle[KEY_TEMPERATURE] = state.temperature
        savedStateHandle[KEY_WEIGHT] = state.bodyweight
        savedStateHandle[KEY_BODY_CONDITION] = state.bodyCondition
        savedStateHandle[KEY_HYDRATION] = state.hydration
        savedStateHandle[KEY_MUCOUS] = state.mucousMembrane
        savedStateHandle[KEY_THYROID] = state.palpableThyroid
        savedStateHandle[KEY_THYROID_NOTE] = state.palpableThyroidNote
        savedStateHandle[KEY_AUSCULTATION] = state.auscultation
        savedStateHandle[KEY_AUSCULTATION_NOTE] = state.auscultationNote
        savedStateHandle[KEY_ABDOMINAL] = state.abdominalPalpation
        savedStateHandle[KEY_ABDOMINAL_NOTE] = state.abdominalPalpationNote
        savedStateHandle[KEY_FINDINGS] = state.additionalFindings
        savedStateHandle[KEY_INDICATIONS] = state.indications
    }

    private fun clearDraft() {
        listOf(
            KEY_TYPE, KEY_DATE, KEY_TITLE, KEY_TEMPERATURE, KEY_WEIGHT, KEY_BODY_CONDITION,
            KEY_HYDRATION, KEY_MUCOUS, KEY_THYROID, KEY_THYROID_NOTE, KEY_AUSCULTATION,
            KEY_AUSCULTATION_NOTE, KEY_ABDOMINAL, KEY_ABDOMINAL_NOTE, KEY_FINDINGS, KEY_INDICATIONS,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private fun formatAmount(text: String): String {
        val value = parseAmount(text) ?: return text.trim()
        return String.format(java.util.Locale.US, "%.2f", value)
    }

    private companion object {
        const val KEY_ANIMAL = "animalLocalId"
        const val KEY_APPOINTMENT = "appointmentLocalId"
        const val KEY_TYPE = "draft_consultation_type"
        const val KEY_DATE = "draft_consultation_date"
        const val KEY_TITLE = "draft_consultation_title"
        const val KEY_TEMPERATURE = "draft_consultation_temperature"
        const val KEY_WEIGHT = "draft_consultation_weight"
        const val KEY_BODY_CONDITION = "draft_consultation_body_condition"
        const val KEY_HYDRATION = "draft_consultation_hydration"
        const val KEY_MUCOUS = "draft_consultation_mucous"
        const val KEY_THYROID = "draft_consultation_thyroid"
        const val KEY_THYROID_NOTE = "draft_consultation_thyroid_note"
        const val KEY_AUSCULTATION = "draft_consultation_auscultation"
        const val KEY_AUSCULTATION_NOTE = "draft_consultation_auscultation_note"
        const val KEY_ABDOMINAL = "draft_consultation_abdominal"
        const val KEY_ABDOMINAL_NOTE = "draft_consultation_abdominal_note"
        const val KEY_FINDINGS = "draft_consultation_findings"
        const val KEY_INDICATIONS = "draft_consultation_indications"
        const val ERROR_TYPE = "Elegí el tipo de consulta."
        const val ERROR_DATE = "Fecha inválida (AAAA-MM-DD)."
        const val ERROR_TEMPERATURE = "La temperatura debe estar entre 20 y 45 °C."
        const val ERROR_WEIGHT = "El peso debe estar entre 0,01 y 999 kg."
    }
}

@Composable
fun ConsultationFormScreen(
    onDone: () -> Unit,
    viewModel: ConsultationFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val types by viewModel.types.collectAsStateWithLifecycle()
    val fieldError = state.errorRes?.let { stringResource(it) } ?: state.error
    val haptics = LocalHapticFeedback.current

    DiscardChangesHandler(dirty = state.dirty, onDiscard = onDone)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.fromAppointment) {
            Text(
                stringResource(R.string.clinical_attend_appointment),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        FormSectionHeading(stringResource(R.string.clinical_section_data))
        Selector(
            label = "${stringResource(R.string.field_consultation_type)} *",
            options = types.map { it.id.toString() to it.name },
            selectedKey = state.consultationTypeId?.toString(),
            onSelect = { key -> viewModel.update { it.copy(consultationTypeId = key.toInt()) } },
        )
        if (state.errorField == "type") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        DateField(
            label = stringResource(R.string.field_date),
            value = state.date,
            onChange = { value -> viewModel.update { it.copy(date = value) } },
            isError = state.errorField == "date",
            supportingText = fieldError.takeIf { state.errorField == "date" },
        )
        FormTextField(
            value = state.title,
            onValueChange = { value -> viewModel.update { it.copy(title = value) } },
            label = stringResource(R.string.field_title),
        )
        FormSectionHeading(stringResource(R.string.clinical_section_vitals))
        FormTextField(
            value = state.temperature,
            onValueChange = { value -> viewModel.update { it.copy(temperature = value) } },
            label = stringResource(R.string.clinical_field_temperature),
            keyboardType = KeyboardType.Decimal,
            isError = state.errorField == "temperature",
            supportingText = fieldError.takeIf { state.errorField == "temperature" },
        )
        ReferenceText(R.string.clinical_field_temperature_reference)
        FormTextField(
            value = state.bodyweight,
            onValueChange = { value -> viewModel.update { it.copy(bodyweight = value) } },
            label = stringResource(R.string.clinical_field_weight),
            keyboardType = KeyboardType.Decimal,
            isError = state.errorField == "weight",
            supportingText = fieldError.takeIf { state.errorField == "weight" },
        )
        ReferenceText(R.string.clinical_field_weight_reference)
        Text(stringResource(R.string.field_body_condition))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (0..4).forEach { value ->
                FilterChip(
                    selected = state.bodyCondition == value.toString(),
                    onClick = { viewModel.update { it.copy(bodyCondition = value.toString()) } },
                    label = { Text(value.toString()) },
                )
            }
        }
        ReferenceText(R.string.clinical_field_body_condition_reference)
        ClinicalTextField(
            value = state.hydration,
            label = R.string.field_hydration,
            onChange = { value -> viewModel.update { it.copy(hydration = value) } },
        )
        ClinicalTextField(
            value = state.mucousMembrane,
            label = R.string.field_mucous,
            onChange = { value -> viewModel.update { it.copy(mucousMembrane = value) } },
        )
        FormSectionHeading(stringResource(R.string.clinical_section_exam))
        var openExamSection by rememberSaveable { mutableStateOf<String?>(EXAM_SECTION_THYROID) }
        AccordionSection(
            title = stringResource(R.string.clinical_exam_section_thyroid),
            expanded = openExamSection == EXAM_SECTION_THYROID,
            onToggle = {
                openExamSection = if (openExamSection == EXAM_SECTION_THYROID) null else EXAM_SECTION_THYROID
            },
        ) {
            ClinicalTextField(
                value = state.palpableThyroid,
                label = R.string.field_thyroid,
                onChange = { value -> viewModel.update { it.copy(palpableThyroid = value) } },
            )
            ClinicalTextField(
                value = state.palpableThyroidNote,
                label = R.string.field_thyroid_note,
                onChange = { value -> viewModel.update { it.copy(palpableThyroidNote = value) } },
            )
        }
        AccordionSection(
            title = stringResource(R.string.clinical_exam_section_auscultation),
            expanded = openExamSection == EXAM_SECTION_AUSCULTATION,
            onToggle = {
                openExamSection = if (openExamSection == EXAM_SECTION_AUSCULTATION) null else EXAM_SECTION_AUSCULTATION
            },
        ) {
            ClinicalTextField(
                value = state.auscultation,
                label = R.string.field_auscultation,
                onChange = { value -> viewModel.update { it.copy(auscultation = value) } },
            )
            ClinicalTextField(
                value = state.auscultationNote,
                label = R.string.field_auscultation_note,
                onChange = { value -> viewModel.update { it.copy(auscultationNote = value) } },
            )
        }
        AccordionSection(
            title = stringResource(R.string.clinical_exam_section_abdominal),
            expanded = openExamSection == EXAM_SECTION_ABDOMINAL,
            onToggle = {
                openExamSection = if (openExamSection == EXAM_SECTION_ABDOMINAL) null else EXAM_SECTION_ABDOMINAL
            },
        ) {
            ClinicalTextField(
                value = state.abdominalPalpation,
                label = R.string.field_abdominal,
                onChange = { value -> viewModel.update { it.copy(abdominalPalpation = value) } },
            )
            ClinicalTextField(
                value = state.abdominalPalpationNote,
                label = R.string.field_abdominal_note,
                onChange = { value -> viewModel.update { it.copy(abdominalPalpationNote = value) } },
            )
        }
        OutlinedTextField(
            value = state.additionalFindings,
            onValueChange = { value -> viewModel.update { it.copy(additionalFindings = value) } },
            label = { Text(stringResource(R.string.field_findings)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.indications,
            onValueChange = { value -> viewModel.update { it.copy(indications = value) } },
            label = { Text(stringResource(R.string.field_indications)) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (fieldError != null && state.errorField == null) {
            Text(fieldError, color = MaterialTheme.colorScheme.error)
        }

        Button(
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.save(onDone)
            },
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

private const val EXAM_SECTION_THYROID = "thyroid"
private const val EXAM_SECTION_AUSCULTATION = "auscultation"
private const val EXAM_SECTION_ABDOMINAL = "abdominal"

@Composable
private fun FormSectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun ReferenceText(labelRes: Int) {
    Text(
        stringResource(labelRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AccordionSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (expanded) {
                        Icons.Default.KeyboardArrowUp
                    } else {
                        Icons.Default.KeyboardArrowDown
                    },
                    contentDescription = stringResource(
                        if (expanded) R.string.help_collapse else R.string.help_expand,
                    ),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun ClinicalTextField(
    value: String,
    label: Int,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth(),
    )
}
