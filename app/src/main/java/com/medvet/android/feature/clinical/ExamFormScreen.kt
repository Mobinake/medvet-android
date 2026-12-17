package com.medvet.android.feature.clinical

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.core.attachments.attachmentMimeType
import com.medvet.android.core.attachments.isImageAttachment
import com.medvet.android.data.local.ExamCategoryEntity
import com.medvet.android.data.local.ExamNameEntity
import com.medvet.android.data.repository.EXAM_TYPE_ANNEX
import com.medvet.android.data.repository.EXAM_TYPE_COLLECT
import com.medvet.android.data.repository.EXAM_TYPE_REQUEST
import com.medvet.android.data.repository.ClinicalCatalogRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ExamDraft
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.ui.DateField
import com.medvet.android.ui.DiscardChangesHandler
import com.medvet.android.ui.FormTextField
import com.medvet.android.ui.Selector
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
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
    val editingNameId: String? = null,
    val error: String? = null,
    val errorRes: Int? = null,
    val errorField: String? = null,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val saved: Boolean = false,
)

@HiltViewModel
class ExamFormViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    private val catalog: ClinicalCatalogRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        restoreDraft()?.copy(dirty = true)
            ?: ExamFormState(animalLocalId = savedStateHandle[KEY_ANIMAL] ?: ""),
    )
    val uiState: StateFlow<ExamFormState> = _state

    val catalogState: StateFlow<ExamCatalogState> = combine(
        catalog.examCategories(),
        catalog.examNames(),
        catalog.failedExamNames(),
    ) { categories, names, failed ->
        ExamCatalogState(
            categories = categories,
            names = names,
            nameErrors = failed
                .filter { it.terminal }
                .mapNotNull { op -> op.lastError?.let { op.entityLocalId to it } }
                .toMap(),
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExamCatalogState())

    fun update(transform: (ExamFormState) -> ExamFormState) {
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

    fun toggleName(localId: String) {
        val selected = _state.value.selectedIds
        update {
            it.copy(selectedIds = if (localId in selected) selected - localId else selected + localId)
        }
    }

    fun onAttachmentPicked(path: String, name: String) {
        update { it.copy(attachmentPath = path, attachmentName = name) }
    }

    fun onAttachmentError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun clearAttachment() {
        update { it.copy(attachmentPath = null, attachmentName = null) }
    }

    fun quickCreate() {
        val state = _state.value
        val name = state.quickName.trim()
        val category = state.quickCategoryId
        if (name.isBlank() || category == null) {
            _state.value = state.copy(
                error = ERROR_QUICK,
                errorRes = R.string.error_form_exam_quick,
                errorField = "quick",
            )
            return
        }
        val editingId = state.editingNameId
        if (editingId != null) {
            viewModelScope.launch {
                catalog.updateExamName(editingId, name, state.quickPrice, category).fold(
                    onSuccess = {
                        update {
                            it.copy(editingNameId = null, quickName = "", quickPrice = "")
                        }
                    },
                    onFailure = { failure ->
                        _state.value = _state.value.copy(error = failure.message ?: ERROR_QUICK)
                    },
                )
            }
            return
        }
        viewModelScope.launch {
            catalog.quickCreateExamName(name, state.quickPrice, category).fold(
                onSuccess = { created ->
                    update {
                        it.copy(
                            selectedIds = it.selectedIds + created,
                            quickName = "",
                            quickPrice = "",
                        )
                    }
                },
                onFailure = { failure ->
                    _state.value = _state.value.copy(error = failure.message ?: ERROR_QUICK)
                },
            )
        }
    }

    fun retryExamName(localId: String) {
        viewModelScope.launch { catalog.retryExamName(localId) }
    }

    fun editExamName(name: ExamNameEntity) {
        val next = _state.value.copy(
            editingNameId = name.localId,
            quickName = name.name,
            quickPrice = name.price,
            quickCategoryId = name.categoryId,
            error = null,
            errorRes = null,
            errorField = null,
            dirty = true,
        )
        _state.value = next
        persist(next)
    }

    fun cancelEditExamName() {
        update { it.copy(editingNameId = null, quickName = "", quickPrice = "") }
    }

    fun save(onSaved: () -> Unit) {
        val state = _state.value
        if (state.saving) return
        if (state.selectedIds.isEmpty()) {
            _state.value = state.copy(
                error = ERROR_NAMES,
                errorRes = R.string.error_form_exam_names,
                errorField = "names",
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
        viewModelScope.launch {
            _state.value = state.copy(saving = true)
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
    private fun restoreDraft(): ExamFormState? {
        if (!savedStateHandle.contains(KEY_DATE)) return null
        return ExamFormState(
            animalLocalId = savedStateHandle[KEY_ANIMAL] ?: "",
            date = savedStateHandle.get<String>(KEY_DATE).orEmpty().ifBlank { LocalDate.now().toString() },
            examType = savedStateHandle.get<String>(KEY_TYPE) ?: EXAM_TYPE_COLLECT,
            selectedIds = savedStateHandle.get<ArrayList<String>>(KEY_SELECTED).orEmpty().toSet(),
            note = savedStateHandle.get<String>(KEY_NOTE).orEmpty(),
            attachmentPath = savedStateHandle.get<String>(KEY_ATTACHMENT_PATH),
            attachmentName = savedStateHandle.get<String>(KEY_ATTACHMENT_NAME),
            quickName = savedStateHandle.get<String>(KEY_QUICK_NAME).orEmpty(),
            quickPrice = savedStateHandle.get<String>(KEY_QUICK_PRICE).orEmpty(),
            quickCategoryId = savedStateHandle.get<Int>(KEY_QUICK_CATEGORY),
        )
    }

    private fun persist(state: ExamFormState) {
        savedStateHandle[KEY_DATE] = state.date
        savedStateHandle[KEY_TYPE] = state.examType
        savedStateHandle[KEY_SELECTED] = ArrayList(state.selectedIds)
        savedStateHandle[KEY_NOTE] = state.note
        savedStateHandle[KEY_ATTACHMENT_PATH] = state.attachmentPath
        savedStateHandle[KEY_ATTACHMENT_NAME] = state.attachmentName
        savedStateHandle[KEY_QUICK_NAME] = state.quickName
        savedStateHandle[KEY_QUICK_PRICE] = state.quickPrice
        savedStateHandle[KEY_QUICK_CATEGORY] = state.quickCategoryId
    }

    private fun clearDraft() {
        listOf(
            KEY_DATE, KEY_TYPE, KEY_SELECTED, KEY_NOTE, KEY_ATTACHMENT_PATH, KEY_ATTACHMENT_NAME,
            KEY_QUICK_NAME, KEY_QUICK_PRICE, KEY_QUICK_CATEGORY,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private companion object {
        const val KEY_ANIMAL = "animalLocalId"
        const val KEY_DATE = "draft_exam_date"
        const val KEY_TYPE = "draft_exam_type"
        const val KEY_SELECTED = "draft_exam_selected"
        const val KEY_NOTE = "draft_exam_note"
        const val KEY_ATTACHMENT_PATH = "draft_exam_attachment_path"
        const val KEY_ATTACHMENT_NAME = "draft_exam_attachment_name"
        const val KEY_QUICK_NAME = "draft_exam_quick_name"
        const val KEY_QUICK_PRICE = "draft_exam_quick_price"
        const val KEY_QUICK_CATEGORY = "draft_exam_quick_category"
        const val ERROR_NAMES = "Elegí al menos un examen."
        const val ERROR_DATE = "Fecha inválida (AAAA-MM-DD)."
        const val ERROR_QUICK = "Completá nombre y categoría del examen nuevo."
    }
}

data class ExamCatalogState(
    val categories: List<ExamCategoryEntity> = emptyList(),
    val names: List<ExamNameEntity> = emptyList(),
    val nameErrors: Map<String, String> = emptyMap(),
)

/** El selector del sistema acepta fotos y PDF; el mime/extension se valida al copiar. */
private val ATTACHMENT_MIME_FILTER = arrayOf("image/*", "application/pdf")

/** Subtotal orientativo: solo la toma cobra y suma el precio de cada examen elegido. */
internal fun selectedExamTotal(
    names: List<ExamNameEntity>,
    selectedIds: Set<String>,
    examType: String,
): BigDecimal {
    if (examType != EXAM_TYPE_COLLECT) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
    return names
        .filter { it.localId in selectedIds }
        .fold(BigDecimal.ZERO) { total, name -> total + PaymentMath.parseMoney(name.price) }
        .setScale(2, RoundingMode.HALF_UP)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExamFormScreen(
    canQuickCreateName: Boolean,
    onDone: () -> Unit,
    viewModel: ExamFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val catalog by viewModel.catalogState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copyingAttachment by remember { mutableStateOf(false) }
    val fieldError = state.errorRes?.let { stringResource(it) } ?: state.error
    // why: el adjunto del examen puede ser una foto o un PDF, no solo imagen — #49
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || viewModel.uiState.value.saving) return@rememberLauncherForActivityResult
        copyingAttachment = true
        scope.launch {
            copyPickedAttachment(context, uri).fold(
                onSuccess = { (path, name) -> viewModel.onAttachmentPicked(path, name) },
                onFailure = { viewModel.onAttachmentError(it.message ?: "No se pudo adjuntar el archivo.") },
            )
            copyingAttachment = false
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
        Text(stringResource(R.string.clinical_new_exam), style = MaterialTheme.typography.titleLarge)
        DateField(
            label = stringResource(R.string.field_date),
            value = state.date,
            onChange = { value -> viewModel.update { it.copy(date = value) } },
            isError = state.errorField == "date",
            supportingText = fieldError.takeIf { state.errorField == "date" },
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
        SectionTitle("${stringResource(R.string.clinical_exam_names)} *")
        if (state.errorField == "names") {
            Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (catalog.names.isEmpty()) {
            Text(stringResource(R.string.clinical_exam_names_empty), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            catalog.names.forEach { name ->
                val category = catalog.categories.firstOrNull { it.id == name.categoryId }?.name
                val failed = name.localId in catalog.nameErrors
                FilterChip(
                    selected = name.localId in state.selectedIds,
                    onClick = { viewModel.toggleName(name.localId) },
                    label = {
                        val suffix = if (failed) " !" else ""
                        Column {
                            Text(
                                if (category == null) "${name.name}$suffix" else "${name.name} · $category$suffix",
                            )
                            if (state.examType == EXAM_TYPE_COLLECT) {
                                Text(
                                    text = PaymentMath.formatGs(name.price),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    },
                )
            }
        }
        if (state.examType == EXAM_TYPE_COLLECT && state.selectedIds.isNotEmpty()) {
            val subtotal = selectedExamTotal(catalog.names, state.selectedIds, state.examType)
            Text(
                text = stringResource(R.string.clinical_exam_subtotal, PaymentMath.formatGs(subtotal)),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        // why: un nombre rechazado por el servidor no puede trabar el examen; desde aca se
        // reintenta o se corrige antes de volver a encolarlo — #111
        catalog.names.filter { it.localId in catalog.nameErrors }.forEach { name ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.clinical_exam_name_failed,
                        name.name,
                        catalog.nameErrors.getValue(name.localId),
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (canQuickCreateName) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { viewModel.retryExamName(name.localId) }) {
                            Text(stringResource(R.string.retry))
                        }
                        TextButton(onClick = { viewModel.editExamName(name) }) {
                            Text(stringResource(R.string.users_edit))
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> viewModel.update { it.copy(note = value) } },
            label = { Text(stringResource(R.string.field_note)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        SectionTitle(stringResource(R.string.clinical_exam_attachment))
        if (copyingAttachment) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.clinical_attachment_copying), style = MaterialTheme.typography.bodySmall)
            }
        } else if (state.attachmentName == null) {
            OutlinedButton(
                onClick = { picker.launch(ATTACHMENT_MIME_FILTER) },
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.clinical_attachment_pick))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val previewPath = state.attachmentPath
                val previewMime = attachmentMimeType(null, state.attachmentName)
                if (previewPath != null && isImageAttachment(previewMime)) {
                    AsyncImage(
                        model = File(previewPath),
                        contentDescription = state.attachmentName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                    )
                }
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
        }

        if (canQuickCreateName) {
            SectionTitle(stringResource(R.string.clinical_exam_quick_create))
            if (state.editingNameId != null) {
                Text(
                    stringResource(R.string.clinical_exam_name_editing, state.quickName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            FormTextField(
                value = state.quickName,
                onValueChange = { value -> viewModel.update { it.copy(quickName = value) } },
                label = "${stringResource(R.string.clinical_exam_name)} *",
                imeAction = ImeAction.Next,
            )
            FormTextField(
                value = state.quickPrice,
                onValueChange = { value -> viewModel.update { it.copy(quickPrice = value) } },
                label = stringResource(R.string.clinical_exam_price),
                keyboardType = KeyboardType.Decimal,
            )
            if (state.errorField == "quick") {
                Text(fieldError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Selector(
                label = stringResource(R.string.clinical_exam_category),
                options = catalog.categories.map { it.id.toString() to it.name },
                selectedKey = state.quickCategoryId?.toString(),
                onSelect = { key -> viewModel.update { it.copy(quickCategoryId = key.toInt()) } },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = viewModel::quickCreate) {
                    Text(
                        stringResource(
                            if (state.editingNameId == null) {
                                R.string.clinical_exam_quick_create_action
                            } else {
                                R.string.save
                            },
                        ),
                    )
                }
                if (state.editingNameId != null) {
                    TextButton(onClick = viewModel::cancelEditExamName) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        }

        if (fieldError != null && state.errorField == null) {
            Text(fieldError, color = MaterialTheme.colorScheme.error)
        }

        Button(
            onClick = { viewModel.save(onDone) },
            enabled = !state.saving && !copyingAttachment,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.saving) R.string.form_saving else R.string.save))
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.cancel))
        }
    }
}
