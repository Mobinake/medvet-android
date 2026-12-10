package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.medvet.android.data.local.ConsultationTypeEntity
import com.medvet.android.data.repository.AppointmentRepository
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ConsultationDraft
import com.medvet.android.domain.model.AppointmentStatus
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
    val saved: Boolean = false,
    val fromAppointment: Boolean = false,
)

@HiltViewModel
class ConsultationFormViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    catalog: ClinicalCatalogRepository,
    private val appointments: AppointmentRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        ConsultationFormState(
            animalLocalId = savedStateHandle["animalLocalId"] ?: "",
            appointmentLocalId = savedStateHandle["appointmentLocalId"],
            fromAppointment = savedStateHandle.get<String>("appointmentLocalId") != null,
        ),
    )
    val uiState: StateFlow<ConsultationFormState> = _state

    val types: StateFlow<List<ConsultationTypeEntity>> = catalog.consultationTypes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun update(transform: (ConsultationFormState) -> ConsultationFormState) {
        _state.value = transform(_state.value).copy(error = null)
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        val type = state.consultationTypeId
        if (type == null) {
            _state.value = state.copy(error = ERROR_TYPE)
            return
        }
        if (runCatching { LocalDate.parse(state.date) }.isFailure) {
            _state.value = state.copy(error = ERROR_DATE)
            return
        }
        val temperature = parseAmount(state.temperature)
        if (state.temperature.isNotBlank() && (temperature == null || temperature !in 20.0..45.0)) {
            _state.value = state.copy(error = ERROR_TEMPERATURE)
            return
        }
        val weight = parseAmount(state.bodyweight)
        if (state.bodyweight.isNotBlank() && (weight == null || weight !in 0.01..999.0)) {
            _state.value = state.copy(error = ERROR_WEIGHT)
            return
        }
        viewModelScope.launch {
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
                _state.value = state.copy(error = failure.message)
                return@launch
            }
            // why: atender la cita es parte del mismo acto medico; la transicion se encola despues del servicio — #12
            state.appointmentLocalId?.let { id ->
                appointments.transition(id, AppointmentStatus.ATTENDED)
            }
            _state.value = _state.value.copy(saved = true)
            onSaved()
        }
    }

    private fun formatAmount(text: String): String {
        val value = parseAmount(text) ?: return text.trim()
        return String.format(java.util.Locale.US, "%.2f", value)
    }

    private companion object {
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
                if (state.fromAppointment) R.string.clinical_attend_appointment else R.string.clinical_new_consultation,
            ),
            style = MaterialTheme.typography.titleLarge,
        )
        SectionTitle(stringResource(R.string.clinical_section_data))
        Selector(
            label = stringResource(R.string.field_consultation_type),
            options = types.map { it.id.toString() to it.name },
            selectedKey = state.consultationTypeId?.toString(),
            onSelect = { key -> viewModel.update { it.copy(consultationTypeId = key.toInt()) } },
        )
        OutlinedTextField(
            value = state.date,
            onValueChange = { value -> viewModel.update { it.copy(date = value) } },
            label = { Text(stringResource(R.string.field_date)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.title,
            onValueChange = { value -> viewModel.update { it.copy(title = value) } },
            label = { Text(stringResource(R.string.field_title)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SectionTitle(stringResource(R.string.clinical_section_vitals))
        OutlinedTextField(
            value = state.temperature,
            onValueChange = { value -> viewModel.update { it.copy(temperature = value) } },
            label = { Text(stringResource(R.string.field_temperature)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.bodyweight,
            onValueChange = { value -> viewModel.update { it.copy(bodyweight = value) } },
            label = { Text(stringResource(R.string.field_weight)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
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
        SectionTitle(stringResource(R.string.clinical_section_exam))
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
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(onClick = { viewModel.save(onDone) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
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
