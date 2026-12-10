package com.medvet.android.feature.clinical

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.repository.EXAM_TYPE_ANNEX
import com.medvet.android.data.repository.EXAM_TYPE_COLLECT
import com.medvet.android.data.repository.EXAM_TYPE_REQUEST
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ExamDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ExamFormState(
    val animalLocalId: String = "",
    val date: String = LocalDate.now().toString(),
    val examType: String = EXAM_TYPE_COLLECT,
    val selectedIds: Set<String> = emptySet(),
    val note: String = "",
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val quickName: String = "",
    val quickPrice: String = "",
    val quickCategoryId: Int? = null,
    val error: String? = null,
    val saved: Boolean = false,
)

@HiltViewModel
class ExamFormViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    private val catalog: ClinicalCatalogRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        ExamFormState(animalLocalId = savedStateHandle["animalLocalId"] ?: ""),
    )
    val uiState: StateFlow<ExamFormState> = _state

    val catalogState: StateFlow<ExamCatalogState> = combine(
        catalog.examCategories(),
        catalog.examNames(),
    ) { categories, names -> ExamCatalogState(categories, names) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExamCatalogState())

    fun update(transform: (ExamFormState) -> ExamFormState) {
        _state.value = transform(_state.value).copy(error = null)
    }

    fun toggleName(localId: String) {
        val selected = _state.value.selectedIds
        _state.value = _state.value.copy(
            selectedIds = if (localId in selected) selected - localId else selected + localId,
        )
    }

    fun onAttachmentPicked(path: String, name: String) {
        _state.value = _state.value.copy(attachmentPath = path, attachmentName = name, error = null)
    }

    fun onAttachmentError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun clearAttachment() {
        _state.value = _state.value.copy(attachmentPath = null, attachmentName = null)
    }

    fun quickCreate() {
        val state = _state.value
        val name = state.quickName.trim()
        val category = state.quickCategoryId
        if (name.isBlank() || category == null) {
            _state.value = state.copy(error = ERROR_QUICK)
            return
        }
        viewModelScope.launch {
            val created = catalog.quickCreateExamName(name, state.quickPrice, category)
            _state.value = _state.value.copy(
                selectedIds = _state.value.selectedIds + created,
                quickName = "",
                quickPrice = "",
            )
        }
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        if (state.selectedIds.isEmpty()) {
            _state.value = state.copy(error = ERROR_NAMES)
            return
        }
        if (runCatching { LocalDate.parse(state.date) }.isFailure) {
            _state.value = state.copy(error = ERROR_DATE)
            return
        }
        viewModelScope.launch {
            val result = repository.saveExam(
                ExamDraft(
                    animalLocalId = state.animalLocalId,
                    date = state.date,
                    examNameLocalIds = state.selectedIds.toList(),
                    examType = state.examType,
                    note = state.note,
                    attachmentLocalPath = state.attachmentPath,
                    attachmentName = state.attachmentName,
                ),
            )
            val failure = result.exceptionOrNull()
            if (failure != null) {
                _state.value = state.copy(error = failure.message)
                return@launch
            }
            _state.value = _state.value.copy(saved = true)
            onSaved()
        }
    }

    private companion object {
        const val ERROR_NAMES = "Elegí al menos un examen."
        const val ERROR_DATE = "Fecha inválida (AAAA-MM-DD)."
        const val ERROR_QUICK = "Completá nombre y categoría del examen nuevo."
    }
}

data class ExamCatalogState(
    val categories: List<ExamCategoryEntity> = emptyList(),
    val names: List<ExamNameEntity> = emptyList(),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExamFormScreen(
    onDone: () -> Unit,
    viewModel: ExamFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val catalog by viewModel.catalogState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        copyPickedAttachment(context, uri).fold(
            onSuccess = { (path, name) -> viewModel.onAttachmentPicked(path, name) },
            onFailure = { viewModel.onAttachmentError(it.message ?: "No se pudo adjuntar el archivo.") },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.clinical_new_exam), style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = state.date,
            onValueChange = { value -> viewModel.update { it.copy(date = value) } },
            label = { Text(stringResource(R.string.field_date)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SectionTitle(stringResource(R.string.clinical_exam_type))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                EXAM_TYPE_COLLECT to R.string.clinical_exam_collect,
                EXAM_TYPE_REQUEST to R.string.clinical_exam_request,
                EXAM_TYPE_ANNEX to R.string.clinical_exam_annex,
            ).forEach { (value, label) ->
                FilterChip(
                    selected = state.examType == value,
                    onClick = { viewModel.update { it.copy(examType = value) } },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        SectionTitle(stringResource(R.string.clinical_exam_names))
        if (catalog.names.isEmpty()) {
            Text(stringResource(R.string.clinical_exam_names_empty), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            catalog.names.forEach { name ->
                val category = catalog.categories.firstOrNull { it.id == name.categoryId }?.name
                FilterChip(
                    selected = name.localId in state.selectedIds,
                    onClick = { viewModel.toggleName(name.localId) },
                    label = {
                        Text(if (category == null) name.name else "${name.name} · $category")
                    },
                )
            }
        }
        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> viewModel.update { it.copy(note = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            modifier = Modifier.fillMaxWidth(),
        )
        SectionTitle(stringResource(R.string.clinical_exam_attachment))
        if (state.attachmentName == null) {
            OutlinedButton(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.clinical_attachment_pick))
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(state.attachmentName.orEmpty(), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = viewModel::clearAttachment) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }

        SectionTitle(stringResource(R.string.clinical_exam_quick_create))
        OutlinedTextField(
            value = state.quickName,
            onValueChange = { value -> viewModel.update { it.copy(quickName = value) } },
            label = { Text(stringResource(R.string.clinical_exam_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.quickPrice,
            onValueChange = { value -> viewModel.update { it.copy(quickPrice = value) } },
            label = { Text(stringResource(R.string.clinical_exam_price)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Selector(
            label = stringResource(R.string.clinical_exam_category),
            options = catalog.categories.map { it.id.toString() to it.name },
            selectedKey = state.quickCategoryId?.toString(),
            onSelect = { key -> viewModel.update { it.copy(quickCategoryId = key.toInt()) } },
        )
        TextButton(onClick = viewModel::quickCreate) {
            Text(stringResource(R.string.clinical_exam_quick_create_action))
        }

        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(onClick = { viewModel.save(onDone) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }
}
