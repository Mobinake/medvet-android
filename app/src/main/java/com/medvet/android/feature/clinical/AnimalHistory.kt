package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.medvet.android.core.attachments.attachmentMimeType
import com.medvet.android.core.documents.shareDocument
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.data.repository.ExamAttachmentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AnimalHistoryViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    private val attachments: ExamAttachmentRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val timeline: StateFlow<List<TimelineRow>> = repository
        .observeTimeline(savedStateHandle["localId"] ?: "")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _detail = MutableStateFlow<ClinicalDetailUiState>(ClinicalDetailUiState.Hidden)
    val detail: StateFlow<ClinicalDetailUiState> = _detail.asStateFlow()

    fun retry(kind: String, localId: String) {
        viewModelScope.launch { repository.retry(kind, localId) }
    }

    fun openDetail(kind: String, localId: String) {
        _detail.value = ClinicalDetailUiState.Loading
        viewModelScope.launch {
            _detail.value = when (kind) {
                "consultation" -> repository.consultation(localId)
                    ?.let { ClinicalDetailUiState.Consultation(it) }
                    ?: missingDetail()

                "vaccine" -> repository.vaccine(localId)
                    ?.let { ClinicalDetailUiState.Vaccine(it) }
                    ?: missingDetail()

                else -> {
                    val exam = repository.exam(localId)
                    if (exam == null) {
                        missingDetail()
                    } else {
                        ClinicalDetailUiState.Exam(
                            row = exam,
                            examNames = repository.examNamesFor(localId).map { it.name },
                            attachment = attachmentState(exam, attachments::cached),
                        )
                    }
                }
            }
        }
    }

    fun closeDetail() {
        _detail.value = ClinicalDetailUiState.Hidden
    }

    fun downloadAttachment() {
        val current = _detail.value as? ClinicalDetailUiState.Exam ?: return
        val serverId = current.row.serverId ?: return
        if (current.attachment.downloading) return
        _detail.value = current.copy(
            attachment = current.attachment.copy(downloading = true, error = null),
        )
        viewModelScope.launch {
            attachments.download(serverId, current.row.attachmentName).fold(
                onSuccess = { file ->
                    updateAttachment(
                        current.attachment.copy(
                            fileName = current.row.attachmentName ?: file.name,
                            mimeType = attachmentMimeType(
                                null,
                                current.row.attachmentName ?: file.name,
                            ),
                            file = file,
                            downloading = false,
                            pendingUpload = false,
                            error = null,
                        ),
                    )
                },
                onFailure = { error ->
                    updateAttachment(
                        current.attachment.copy(downloading = false, error = attachmentErrorMessage(error)),
                    )
                },
            )
        }
    }

    private fun updateAttachment(attachment: AttachmentUiState) {
        val current = _detail.value as? ClinicalDetailUiState.Exam ?: return
        _detail.value = current.copy(attachment = attachment)
    }

    private fun missingDetail() = ClinicalDetailUiState.Failed("No se encontró el registro clínico.")
}

internal fun canRetryTimeline(
    kind: String,
    canAddConsultation: Boolean,
    canAddVaccine: Boolean,
    canAddExam: Boolean,
): Boolean = when (kind) {
    "consultation" -> canAddConsultation
    "vaccine" -> canAddVaccine
    else -> canAddExam
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimalHistorySection(
    animalLocalId: String,
    canAddConsultation: Boolean,
    canAddVaccine: Boolean,
    canAddExam: Boolean,
    canViewBoosters: Boolean,
    onNewConsultation: () -> Unit,
    onNewVaccine: () -> Unit,
    onNewExam: () -> Unit,
    onOpenBoosters: () -> Unit,
    viewModel: AnimalHistoryViewModel = hiltViewModel(),
    shareViewModel: DocumentShareViewModel = hiltViewModel(),
) {
    val timeline by viewModel.timeline.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val shareState by shareViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // why: el PDF se genera en background y, apenas está listo, se abre el chooser del sistema — #17
    LaunchedEffect(shareState.file) {
        val file = shareState.file ?: return@LaunchedEffect
        if (shareDocument(context, file, "application/pdf", subject = file.name)) {
            shareViewModel.consume()
        } else {
            shareViewModel.shareFailed()
        }
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (canAddConsultation) {
                Button(onClick = onNewConsultation) {
                    Text(stringResource(R.string.clinical_new_consultation_short))
                }
            }
            if (canAddVaccine) {
                Button(onClick = onNewVaccine) {
                    Text(stringResource(R.string.clinical_new_vaccine_short))
                }
            }
            if (canAddExam) {
                Button(onClick = onNewExam) {
                    Text(stringResource(R.string.clinical_new_exam_short))
                }
            }
            OutlinedButton(
                onClick = { shareViewModel.shareHistory(animalLocalId) },
                enabled = !shareState.loading,
            ) {
                Text(stringResource(R.string.document_history_share))
            }
        }
        if (shareState.loading) {
            Text(
                stringResource(R.string.document_generating),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        shareState.errorRes?.let { errorRes ->
            Text(stringResource(errorRes), color = MaterialTheme.colorScheme.error)
        }
        if (canViewBoosters) {
            OutlinedButton(onClick = onOpenBoosters, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.clinical_boosters_title))
            }
        }
        if (timeline.isEmpty()) {
            Text(stringResource(R.string.clinical_history_empty), style = MaterialTheme.typography.bodySmall)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            timeline.forEach { row ->
                TimelineCard(
                    row = row,
                    canRetry = canRetryTimeline(
                        kind = row.kind,
                        canAddConsultation = canAddConsultation,
                        canAddVaccine = canAddVaccine,
                        canAddExam = canAddExam,
                    ),
                    onRetry = { viewModel.retry(row.kind, row.localId) },
                    onOpen = { viewModel.openDetail(row.kind, row.localId) },
                )
            }
        }
    }

    if (detail != ClinicalDetailUiState.Hidden) {
        ClinicalDetailSheet(
            state = detail,
            onDismiss = viewModel::closeDetail,
            onDownload = viewModel::downloadAttachment,
            onSharePrescription = { localId ->
                // why: el feedback de generacion queda fuera del sheet; hay que cerrarlo para que
                // no lo tape al compartir la receta — #80
                viewModel.closeDetail()
                shareViewModel.sharePrescription(localId)
            },
            onShareExamRequest = { localId ->
                viewModel.closeDetail()
                shareViewModel.shareExamRequest(localId)
            },
        )
    }
}
