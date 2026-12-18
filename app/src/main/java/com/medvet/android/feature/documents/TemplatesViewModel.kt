package com.medvet.android.feature.documents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.remote.dto.TemplateRenderDto
import com.medvet.android.data.repository.TEMPLATE_KIND_TEXT
import com.medvet.android.data.repository.TemplateDraft
import com.medvet.android.data.repository.TemplatesRepository
import com.medvet.android.ui.failureDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TemplatesUiState(
    val templates: List<TemplateDto> = emptyList(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val deleted: Boolean = false,
    val rendering: Boolean = false,
    val render: TemplateRenderDto? = null,
    val renderErrorRes: Int? = null,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
)

@HiltViewModel
class TemplatesViewModel @Inject constructor(
    private val repository: TemplatesRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(TemplatesUiState())
    val state: StateFlow<TemplatesUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.list().fold(
                onSuccess = { templates ->
                    _state.update { it.copy(templates = templates, loading = false) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            loading = false,
                            errorRes = templateErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun save(existingId: Int?, draft: TemplateDraft) {
        if (_state.value.saving) return
        val name = draft.name.trim()
        if (name.isBlank()) {
            _state.update { it.copy(errorRes = R.string.templates_name_required) }
            return
        }
        if (draft.kind == TEMPLATE_KIND_TEXT && draft.text.isNullOrBlank()) {
            _state.update { it.copy(errorRes = R.string.templates_text_required) }
            return
        }
        _state.update {
            it.copy(saving = true, saved = false, errorRes = null, errorDetail = null)
        }
        viewModelScope.launch {
            val result = if (existingId == null) {
                repository.create(draft)
            } else {
                repository.update(existingId, draft)
            }
            result.fold(
                onSuccess = {
                    _state.update { it.copy(saving = false, saved = true) }
                    load()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            saving = false,
                            errorRes = templateErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun delete(id: Int) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, deleted = false, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.delete(id).fold(
                onSuccess = {
                    _state.update { it.copy(saving = false, deleted = true) }
                    load()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            saving = false,
                            errorRes = templateErrorRes(error),
                            errorDetail = error.failureDetail(),
                        )
                    }
                },
            )
        }
    }

    fun render(templateId: Int, animalId: String?, clientId: String?) {
        if (_state.value.rendering) return
        val animal = parseOptionalId(animalId)
        val client = parseOptionalId(clientId)
        if (animal == INVALID_ID || client == INVALID_ID) {
            _state.update { it.copy(renderErrorRes = R.string.templates_error_invalid) }
            return
        }
        _state.update {
            it.copy(rendering = true, render = null, renderErrorRes = null)
        }
        viewModelScope.launch {
            repository.render(templateId, animal, client).fold(
                onSuccess = { rendered ->
                    _state.update { it.copy(rendering = false, render = rendered) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            rendering = false,
                            renderErrorRes = R.string.templates_render_error,
                        )
                    }
                },
            )
        }
    }

    fun clearRender() {
        _state.update { it.copy(render = null, renderErrorRes = null, rendering = false) }
    }

    fun consumeSaved() {
        _state.update { it.copy(saved = false) }
    }

    fun consumeDeleted() {
        _state.update { it.copy(deleted = false) }
    }

    fun clearError() {
        _state.update { it.copy(errorRes = null, errorDetail = null) }
    }

    private fun parseOptionalId(raw: String?): Int? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return value.toIntOrNull()?.takeIf { it > 0 } ?: INVALID_ID
    }

    private companion object {
        const val INVALID_ID = -1
    }
}
