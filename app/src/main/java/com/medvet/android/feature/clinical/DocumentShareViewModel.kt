package com.medvet.android.feature.clinical

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.repository.ClinicalDocumentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Estado del documento que se acaba de generar para compartir por el Share Sheet. */
data class DocumentShareState(
    val loading: Boolean = false,
    val file: File? = null,
    val errorRes: Int? = null,
)

@HiltViewModel
class DocumentShareViewModel @Inject constructor(
    private val documents: ClinicalDocumentRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(DocumentShareState())
    val state: StateFlow<DocumentShareState> = _state.asStateFlow()

    fun shareHistory(animalLocalId: String) = generate { documents.history(animalLocalId) }

    fun sharePrescription(consultationLocalId: String) =
        generate { documents.prescription(consultationLocalId) }

    fun shareExamRequest(examLocalId: String) = generate { documents.examRequest(examLocalId) }

    fun consume() {
        _state.value = DocumentShareState()
    }

    /** El sistema no pudo abrir el chooser (sin apps para compartir o URI no expuesta). */
    fun shareFailed() {
        _state.value = DocumentShareState(errorRes = R.string.document_share_unavailable)
    }

    private fun generate(block: suspend () -> Result<File>) {
        if (_state.value.loading) return
        _state.value = DocumentShareState(loading = true)
        viewModelScope.launch {
            block().fold(
                onSuccess = { file -> _state.value = DocumentShareState(file = file) },
                onFailure = { _state.value = DocumentShareState(errorRes = R.string.document_share_error) },
            )
        }
    }
}
