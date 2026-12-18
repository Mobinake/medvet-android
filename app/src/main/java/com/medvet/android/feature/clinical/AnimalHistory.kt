package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import kotlinx.coroutines.flow.combine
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

    private val _filter = MutableStateFlow<String?>(null)
    val filter: StateFlow<String?> = _filter.asStateFlow()

    val visibleTimeline: StateFlow<List<TimelineRow>> = combine(timeline, _filter, ::filterTimeline)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setFilter(kind: String?) {
        _filter.value = kind
    }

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

internal fun filterTimeline(rows: List<TimelineRow>, kind: String?): List<TimelineRow> =
    if (kind == null) rows else rows.filter { it.kind == kind }

private val TIMELINE_FILTER_KINDS = listOf(
    "consultation" to R.string.clinical_kind_consultation,
    "vaccine" to R.string.clinical_kind_vaccine,
    "exam" to R.string.clinical_kind_exam,
)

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
    val visibleTimeline by viewModel.visibleTimeline.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val shareState by shareViewModel.state.collectAsStateWithLifecycle()
    val preview by shareViewModel.preview.collectAsStateWithLifecycle()
    val emailReady by shareViewModel.emailReady.collectAsStateWithLifecycle()
    val emailState by shareViewModel.email.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(animalLocalId) {
        shareViewModel.refreshEmailAvailability(animalLocalId)
    }

    // why: el PDF se genera en background y, apenas está listo, se abre el chooser del sistema — #17
    LaunchedEffect(shareState.file) {
        val file = shareState.file ?: return@LaunchedEffect
        if (shareDocument(context, file, "application/pdf", subject = file.name)) {
            shareViewModel.consume()
        } else {
            shareViewModel.shareFailed()
        }
    }
    // why: "Ver PDF" abre el visor sin cerrar el sheet; si no hay visor, el error queda en contexto — #141
    LaunchedEffect(preview.file) {
        val file = preview.file ?: return@LaunchedEffect
        if (openAttachment(context, file)) {
            shareViewModel.consumePreview()
        } else {
            shareViewModel.previewFailed()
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
            if (emailReady) {
                OutlinedButton(
                    onClick = { shareViewModel.emailHistory(animalLocalId) },
                    enabled = !emailState.loading,
                ) {
                    Text(stringResource(R.string.email_send_action))
                }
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
        if (emailState.loading) {
            Text(
                stringResource(R.string.email_sending),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (emailState.sent) {
            Text(
                stringResource(R.string.email_sent),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        emailState.errorRes?.let { errorRes ->
            Text(stringResource(errorRes), color = MaterialTheme.colorScheme.error)
        }
        if (canViewBoosters) {
            OutlinedButton(onClick = onOpenBoosters, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.clinical_boosters_title))
            }
        }
        if (timeline.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = filter == null,
                    onClick = { viewModel.setFilter(null) },
                    label = { Text(stringResource(R.string.clinical_filter_all)) },
                )
                TIMELINE_FILTER_KINDS.forEach { (kind, labelRes) ->
                    FilterChip(
                        selected = filter == kind,
                        onClick = { viewModel.setFilter(kind) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
        }
        if (timeline.isEmpty()) {
            Text(stringResource(R.string.clinical_history_empty), style = MaterialTheme.typography.bodySmall)
        } else if (visibleTimeline.isEmpty()) {
            Text(stringResource(R.string.clinical_history_filter_empty), style = MaterialTheme.typography.bodySmall)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visibleTimeline.forEach { row ->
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
            preview = preview,
            canEmail = emailReady,
            onDismiss = {
                viewModel.closeDetail()
                shareViewModel.resetPreview()
            },
            onDownload = viewModel::downloadAttachment,
            onViewPrescription = shareViewModel::previewPrescription,
            onViewExamRequest = shareViewModel::previewExamRequest,
            onRetryPreview = shareViewModel::retryPreview,
            onRetryDownload = viewModel::downloadAttachment,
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
            onEmailPrescription = { localId ->
                viewModel.closeDetail()
                shareViewModel.emailPrescription(localId)
            },
            onEmailExamRequest = { localId ->
                viewModel.closeDetail()
                shareViewModel.emailExamRequest(localId)
            },
        )
    }
}
