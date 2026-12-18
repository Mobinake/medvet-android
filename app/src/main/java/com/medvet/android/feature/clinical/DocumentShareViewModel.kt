package com.medvet.android.feature.clinical

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.repository.ClinicalDocumentRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.domain.model.EmailLog
import com.medvet.android.ui.messageRes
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

/** Estado del envío de un documento clínico como adjunto de correo. */
data class EmailShareState(
    val loading: Boolean = false,
    val sent: Boolean = false,
    val errorRes: Int? = null,
)

enum class DocumentKind { PRESCRIPTION, EXAM_REQUEST }

data class DocumentPreviewRequest(val kind: DocumentKind, val localId: String)

/** Estado de "Ver PDF": se abre el visor sin cerrar el detalle y el reintento conserva el pedido. */
data class DocumentPreviewState(
    val loading: Boolean = false,
    val file: File? = null,
    val errorRes: Int? = null,
    val request: DocumentPreviewRequest? = null,
)

@HiltViewModel
class DocumentShareViewModel @Inject constructor(
    private val documents: ClinicalDocumentRepository,
    private val emails: EmailRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(DocumentShareState())
    val state: StateFlow<DocumentShareState> = _state.asStateFlow()

    private val _preview = MutableStateFlow(DocumentPreviewState())
    val preview: StateFlow<DocumentPreviewState> = _preview.asStateFlow()

    private val _emailReady = MutableStateFlow(false)
    val emailReady: StateFlow<Boolean> = _emailReady.asStateFlow()

    private val _email = MutableStateFlow(EmailShareState())
    val email: StateFlow<EmailShareState> = _email.asStateFlow()

    fun refreshEmailAvailability(animalLocalId: String) {
        viewModelScope.launch {
            _emailReady.value = documents.canEmail(animalLocalId)
        }
    }

    fun shareHistory(animalLocalId: String) = generate { documents.history(animalLocalId) }

    fun sharePrescription(consultationLocalId: String) =
        generate { documents.prescription(consultationLocalId) }

    fun shareExamRequest(examLocalId: String) = generate { documents.examRequest(examLocalId) }

    fun emailHistory(animalLocalId: String) = sendEmail(
        recipient = { documents.recipientEmailForAnimal(animalLocalId) },
        generate = { documents.history(animalLocalId) },
    )

    fun emailPrescription(consultationLocalId: String) = sendEmail(
        recipient = { documents.recipientEmailForConsultation(consultationLocalId) },
        generate = { documents.prescription(consultationLocalId) },
    )

    fun emailExamRequest(examLocalId: String) = sendEmail(
        recipient = { documents.recipientEmailForExam(examLocalId) },
        generate = { documents.examRequest(examLocalId) },
    )

    fun consumeEmail() {
        _email.value = EmailShareState()
    }

    fun previewPrescription(consultationLocalId: String) =
        preview(DocumentPreviewRequest(DocumentKind.PRESCRIPTION, consultationLocalId))

    fun previewExamRequest(examLocalId: String) =
        preview(DocumentPreviewRequest(DocumentKind.EXAM_REQUEST, examLocalId))

    fun retryPreview() {
        _preview.value.request?.let(::preview)
    }

    fun consumePreview() {
        _preview.value = _preview.value.copy(file = null)
    }

    /** El sistema no pudo abrir el visor del PDF; se conserva el pedido para reintentar. */
    fun previewFailed() {
        _preview.value = _preview.value.copy(file = null, errorRes = R.string.clinical_attachment_no_viewer)
    }

    fun resetPreview() {
        _preview.value = DocumentPreviewState()
    }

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

    private fun sendEmail(
        recipient: suspend () -> String?,
        generate: suspend () -> Result<File>,
    ) {
        if (_email.value.loading) return
        _email.value = EmailShareState(loading = true)
        viewModelScope.launch {
            val toEmail = recipient()
            if (toEmail.isNullOrBlank()) {
                _email.value = EmailShareState(errorRes = R.string.email_no_recipient)
                return@launch
            }
            generate().fold(
                onSuccess = { file ->
                    emails.send(
                        toEmail = toEmail,
                        subject = file.name,
                        body = "",
                        kind = EmailLog.KIND_DOCUMENT,
                        attachment = file,
                    ).fold(
                        onSuccess = { log ->
                            _email.value = if (log.isSent) {
                                EmailShareState(sent = true)
                            } else {
                                EmailShareState(errorRes = R.string.email_send_failed)
                            }
                        },
                        onFailure = { error ->
                            _email.value = EmailShareState(errorRes = error.messageRes())
                        },
                    )
                },
                onFailure = {
                    _email.value = EmailShareState(errorRes = R.string.document_share_error)
                },
            )
        }
    }

    private fun preview(request: DocumentPreviewRequest) {
        if (_preview.value.loading) return
        _preview.value = DocumentPreviewState(loading = true, request = request)
        viewModelScope.launch {
            val result = when (request.kind) {
                DocumentKind.PRESCRIPTION -> documents.prescription(request.localId)
                DocumentKind.EXAM_REQUEST -> documents.examRequest(request.localId)
            }
            _preview.value = result.fold(
                onSuccess = { file -> DocumentPreviewState(file = file, request = request) },
                onFailure = {
                    DocumentPreviewState(errorRes = R.string.document_share_error, request = request)
                },
            )
        }
    }
}
