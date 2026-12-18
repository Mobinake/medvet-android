package com.medvet.android.feature.documents

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.core.documents.documentsExpiringSoon
import com.medvet.android.core.documents.parseDocumentExpiry
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.dto.DocumentDto
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.repository.DocumentUploadDraft
import com.medvet.android.data.repository.DocumentsRepository
import com.medvet.android.data.repository.TEMPLATE_KIND_FILE_DESCRIPTOR
import com.medvet.android.data.repository.TemplatesRepository
import com.medvet.android.ui.failureDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UploadDraftUi(
    val source: PickedDocument,
    val name: String,
    val expiryDate: String = "",
    val templateId: Int? = null,
)

data class DocumentEditUi(
    val document: DocumentDto,
    val name: String,
    val expiryDate: String = "",
)

enum class DocumentFileAction { VIEW, SHARE }

data class DocumentFileEvent(
    val file: File,
    val mimeType: String,
    val action: DocumentFileAction,
)

data class DocumentsUiState(
    val animalId: Int? = null,
    val clientId: Int? = null,
    val subjectName: String? = null,
    val documents: List<DocumentDto> = emptyList(),
    val templates: List<TemplateDto> = emptyList(),
    val expiringSoon: List<DocumentDto> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val uploading: Boolean = false,
    val busy: Boolean = false,
    val downloadingId: Int? = null,
    val uploadDraft: UploadDraftUi? = null,
    val editDraft: DocumentEditUi? = null,
    val fileEvent: DocumentFileEvent? = null,
    val messageRes: Int? = null,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
)

@HiltViewModel
class DocumentsViewModel @Inject constructor(
    private val documents: DocumentsRepository,
    private val templates: TemplatesRepository,
    private val clock: Clock,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val animalId: Int? = savedStateHandle[KEY_ANIMAL_ID]
    private val clientId: Int? = savedStateHandle[KEY_CLIENT_ID]
    private val subjectName: String? = savedStateHandle[KEY_SUBJECT_NAME]

    private val _state = MutableStateFlow(
        DocumentsUiState(
            animalId = animalId,
            clientId = clientId,
            subjectName = subjectName,
        ),
    )
    val state: StateFlow<DocumentsUiState> = _state.asStateFlow()

    init {
        load(initial = true)
    }

    fun refresh() {
        if (_state.value.loading || _state.value.refreshing) return
        load(initial = false)
    }

    fun onPickedDocument(picked: PickedDocument) {
        if (_state.value.uploading) return
        _state.update {
            it.copy(
                uploadDraft = UploadDraftUi(source = picked, name = picked.name),
                errorRes = null,
                errorDetail = null,
                messageRes = null,
            )
        }
    }

    fun onPickError(error: Throwable) {
        val res = when (error) {
            is DocumentPickException -> error.reason.messageRes()
            else -> R.string.documents_pick_error_read
        }
        _state.update { it.copy(errorRes = res, errorDetail = null) }
    }

    fun onUploadNameChange(value: String) {
        _state.update { current ->
            val draft = current.uploadDraft ?: return@update current
            current.copy(uploadDraft = draft.copy(name = value), errorRes = null)
        }
    }

    fun onUploadExpiryChange(value: String) {
        _state.update { current ->
            val draft = current.uploadDraft ?: return@update current
            current.copy(uploadDraft = draft.copy(expiryDate = value), errorRes = null)
        }
    }

    fun onUploadTemplateChange(templateId: Int?) {
        _state.update { current ->
            val draft = current.uploadDraft ?: return@update current
            current.copy(uploadDraft = draft.copy(templateId = templateId), errorRes = null)
        }
    }

    fun cancelUpload() {
        if (_state.value.uploading) return
        _state.update { it.copy(uploadDraft = null, errorRes = null, errorDetail = null) }
    }

    fun confirmUpload() {
        val current = _state.value
        val draft = current.uploadDraft ?: return
        if (current.uploading) return
        val name = draft.name.trim()
        if (name.isBlank()) {
            _state.update { it.copy(errorRes = R.string.documents_name_required) }
            return
        }
        val expiry = validateExpiry(draft.expiryDate) ?: return
        if (draft.templateId != null) {
            val template = current.templates.firstOrNull { it.id == draft.templateId }
            if (template?.hasExpiryDate == true && expiry.isNullOrBlank()) {
                _state.update { it.copy(errorRes = R.string.documents_expiry_required) }
                return
            }
        }
        _state.update { it.copy(uploading = true, errorRes = null, errorDetail = null, messageRes = null) }
        viewModelScope.launch {
            documents.upload(
                DocumentUploadDraft(
                    name = name,
                    file = draft.source.file,
                    mimeType = draft.source.mimeType,
                    animalId = current.animalId,
                    clientId = current.clientId,
                    templateId = draft.templateId,
                    expiryDate = expiry,
                ),
            ).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            uploading = false,
                            uploadDraft = null,
                            messageRes = R.string.documents_uploaded,
                        )
                    }
                    loadDocuments()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            uploading = false,
                            errorRes = documentErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun beginEdit(document: DocumentDto) {
        if (_state.value.busy || _state.value.uploading) return
        _state.update {
            it.copy(
                editDraft = DocumentEditUi(
                    document = document,
                    name = document.name,
                    expiryDate = document.expiryDate.orEmpty(),
                ),
                errorRes = null,
                errorDetail = null,
                messageRes = null,
            )
        }
    }

    fun onEditNameChange(value: String) {
        _state.update { current ->
            val draft = current.editDraft ?: return@update current
            current.copy(editDraft = draft.copy(name = value), errorRes = null)
        }
    }

    fun onEditExpiryChange(value: String) {
        _state.update { current ->
            val draft = current.editDraft ?: return@update current
            current.copy(editDraft = draft.copy(expiryDate = value), errorRes = null)
        }
    }

    fun cancelEdit() {
        if (_state.value.busy) return
        _state.update { it.copy(editDraft = null, errorRes = null, errorDetail = null) }
    }

    fun confirmEdit() {
        val current = _state.value
        val draft = current.editDraft ?: return
        if (current.busy) return
        val name = draft.name.trim()
        if (name.isBlank()) {
            _state.update { it.copy(errorRes = R.string.documents_name_required) }
            return
        }
        val expiry = validateExpiry(draft.expiryDate) ?: return
        _state.update { it.copy(busy = true, errorRes = null, errorDetail = null, messageRes = null) }
        viewModelScope.launch {
            documents.update(
                id = draft.document.id,
                name = name,
                expiryDate = expiry,
                templateId = draft.document.templateId,
            ).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            busy = false,
                            editDraft = null,
                            messageRes = R.string.documents_updated,
                        )
                    }
                    loadDocuments()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            busy = false,
                            errorRes = documentErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun delete(document: DocumentDto) {
        val current = _state.value
        if (current.busy) return
        _state.update { it.copy(busy = true, errorRes = null, errorDetail = null, messageRes = null) }
        viewModelScope.launch {
            documents.delete(document.id).fold(
                onSuccess = {
                    _state.update {
                        it.copy(busy = false, messageRes = R.string.documents_deleted)
                    }
                    loadDocuments()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            busy = false,
                            errorRes = documentErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun openFile(document: DocumentDto, action: DocumentFileAction) {
        val current = _state.value
        if (current.downloadingId != null) return
        _state.update { it.copy(downloadingId = document.id, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            documents.download(document).fold(
                onSuccess = { file ->
                    _state.update {
                        it.copy(
                            downloadingId = null,
                            fileEvent = DocumentFileEvent(file, document.mimeType, action),
                        )
                    }
                },
                onFailure = { error ->
                    val res = if (error.toApiFailure() is ApiFailure.Network) {
                        R.string.documents_error_offline
                    } else {
                        R.string.documents_file_unavailable
                    }
                    _state.update {
                        it.copy(
                            downloadingId = null,
                            errorRes = res,
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun onFileActionFailed(action: DocumentFileAction) {
        val res = if (action == DocumentFileAction.VIEW) {
            R.string.documents_viewer_unavailable
        } else {
            R.string.documents_share_unavailable
        }
        _state.update { it.copy(fileEvent = null, errorRes = res, errorDetail = null) }
    }

    fun consumeFileEvent() {
        _state.update { it.copy(fileEvent = null) }
    }

    fun consumeMessage() {
        _state.update { it.copy(messageRes = null) }
    }

    fun clearError() {
        _state.update { it.copy(errorRes = null, errorDetail = null) }
    }

    private fun validateExpiry(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        if (parseDocumentExpiry(value) == null) {
            _state.update { it.copy(errorRes = R.string.documents_expiry_invalid) }
            return null
        }
        return value
    }

    private fun load(initial: Boolean) {
        _state.update {
            it.copy(
                loading = initial,
                refreshing = !initial,
                errorRes = null,
                errorDetail = null,
            )
        }
        viewModelScope.launch {
            val docsResult = documents.listDocuments(
                animalId = animalId,
                clientId = clientId,
            )
            val templatesResult = templates.list(kind = TEMPLATE_KIND_FILE_DESCRIPTOR)
            _state.update { current ->
                val docs = docsResult.getOrNull() ?: current.documents
                val templateList = templatesResult.getOrNull() ?: current.templates
                val error = docsResult.exceptionOrNull() ?: templatesResult.exceptionOrNull()
                current.copy(
                    documents = docs,
                    templates = templateList,
                    expiringSoon = documentsExpiringSoon(docs, LocalDate.now(clock)),
                    loading = false,
                    refreshing = false,
                    errorRes = error?.let(::documentErrorRes) ?: current.errorRes,
                    errorDetail = error?.failureDetail() ?: current.errorDetail,
                )
            }
        }
    }

    private fun loadDocuments(refreshTemplates: Boolean = false) {
        viewModelScope.launch {
            val docsResult = documents.listDocuments(
                animalId = animalId,
                clientId = clientId,
            )
            val templatesResult = if (refreshTemplates) {
                templates.list(kind = TEMPLATE_KIND_FILE_DESCRIPTOR)
            } else {
                null
            }
            _state.update { current ->
                val docs = docsResult.getOrNull() ?: current.documents
                val error = docsResult.exceptionOrNull() ?: templatesResult?.exceptionOrNull()
                current.copy(
                    documents = docs,
                    templates = templatesResult?.getOrNull() ?: current.templates,
                    expiringSoon = documentsExpiringSoon(docs, LocalDate.now(clock)),
                    errorRes = error?.let(::documentErrorRes) ?: current.errorRes,
                    errorDetail = error?.failureDetail() ?: current.errorDetail,
                )
            }
        }
    }

    companion object {
        const val KEY_ANIMAL_ID = "animalId"
        const val KEY_CLIENT_ID = "clientId"
        const val KEY_SUBJECT_NAME = "subjectName"
    }
}
