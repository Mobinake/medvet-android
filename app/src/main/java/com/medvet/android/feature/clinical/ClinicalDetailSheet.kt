package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.medvet.android.R
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.SyncStatus
import com.medvet.android.data.local.VaccineEntity
import com.medvet.android.data.repository.EXAM_TYPE_ANNEX
import com.medvet.android.data.repository.EXAM_TYPE_REQUEST
import com.medvet.android.feature.clients.syncLabel

/**
 * Panel de detalle de un servicio clinico con todos sus campos y el adjunto del examen.
 * why: la historia del animal solo listaba filas resumidas — #49
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClinicalDetailSheet(
    state: ClinicalDetailUiState,
    preview: DocumentPreviewState,
    canEmail: Boolean,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onViewPrescription: (String) -> Unit,
    onViewExamRequest: (String) -> Unit,
    onRetryPreview: () -> Unit,
    onRetryDownload: () -> Unit,
    onSharePrescription: (String) -> Unit,
    onShareExamRequest: (String) -> Unit,
    onEmailPrescription: (String) -> Unit,
    onEmailExamRequest: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (state) {
                ClinicalDetailUiState.Hidden -> Unit
                ClinicalDetailUiState.Loading -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.clinical_detail_loading), style = MaterialTheme.typography.bodySmall)
                    }
                }
                is ClinicalDetailUiState.Failed -> Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                )
                is ClinicalDetailUiState.Consultation -> ConsultationDetail(
                    row = state.row,
                    preview = preview,
                    canEmail = canEmail,
                    onViewPrescription = onViewPrescription,
                    onRetryPreview = onRetryPreview,
                    onSharePrescription = onSharePrescription,
                    onEmailPrescription = onEmailPrescription,
                )
                is ClinicalDetailUiState.Vaccine -> VaccineDetail(state.row)
                is ClinicalDetailUiState.Exam -> ExamDetail(
                    state = state,
                    preview = preview,
                    canEmail = canEmail,
                    onDownload = onDownload,
                    onRetryDownload = onRetryDownload,
                    onViewExamRequest = onViewExamRequest,
                    onRetryPreview = onRetryPreview,
                    onShareExamRequest = onShareExamRequest,
                    onEmailExamRequest = onEmailExamRequest,
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
private fun ConsultationDetail(
    row: ConsultationEntity,
    preview: DocumentPreviewState,
    canEmail: Boolean,
    onViewPrescription: (String) -> Unit,
    onRetryPreview: () -> Unit,
    onSharePrescription: (String) -> Unit,
    onEmailPrescription: (String) -> Unit,
) {
    DetailHeader(stringResource(R.string.clinical_kind_consultation), row.consultationTypeName)
    DetailLine(R.string.field_date, row.date)
    DetailLine(R.string.field_title, row.title)
    SectionTitle(stringResource(R.string.clinical_section_vitals))
    DetailLine(R.string.field_temperature, row.temperature)
    DetailLine(R.string.field_weight, row.bodyweight)
    DetailLine(R.string.field_body_condition, row.bodyCondition)
    DetailLine(R.string.field_hydration, row.hydration)
    DetailLine(R.string.field_mucous, row.mucousMembrane)
    SectionTitle(stringResource(R.string.clinical_section_exam))
    DetailLine(R.string.field_thyroid, row.palpableThyroid)
    DetailLine(R.string.field_thyroid_note, row.palpableThyroidNote)
    DetailLine(R.string.field_auscultation, row.auscultation)
    DetailLine(R.string.field_auscultation_note, row.auscultationNote)
    DetailLine(R.string.field_abdominal, row.abdominalPalpation)
    DetailLine(R.string.field_abdominal_note, row.abdominalPalpationNote)
    DetailLine(R.string.field_findings, row.additionalFindings)
    DetailLine(R.string.field_indications, row.indications)
    CostAndSync(row.serviceCost, row.paid, row.syncStatus)
    DocumentViewBlock(
        preview = preview,
        enabled = !preview.loading,
        onView = { onViewPrescription(row.localId) },
        onRetry = onRetryPreview,
    )
    OutlinedButton(
        onClick = { onSharePrescription(row.localId) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.document_prescription_share))
    }
    if (canEmail) {
        OutlinedButton(
            onClick = { onEmailPrescription(row.localId) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.email_send_action))
        }
    }
}

@Composable
private fun VaccineDetail(row: VaccineEntity) {
    DetailHeader(stringResource(R.string.clinical_kind_vaccine), row.vaccineTypeName)
    DetailLine(R.string.field_date, row.date)
    DetailLine(R.string.clinical_lot, row.lot)
    DetailLine(R.string.clinical_booster_custom_short, row.booster)
    DetailLine(R.string.clinical_booster_frequency, boosterLabel(row.boosterFrequency))
    DetailLine(R.string.field_note, row.note)
    CostAndSync(row.serviceCost, row.paid, row.syncStatus)
}

@Composable
private fun ExamDetail(
    state: ClinicalDetailUiState.Exam,
    preview: DocumentPreviewState,
    canEmail: Boolean,
    onDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onViewExamRequest: (String) -> Unit,
    onRetryPreview: () -> Unit,
    onShareExamRequest: (String) -> Unit,
    onEmailExamRequest: (String) -> Unit,
) {
    val row: ExamEntity = state.row
    DetailHeader(stringResource(R.string.clinical_kind_exam), examTypeLabel(row.examType))
    DetailLine(R.string.field_date, row.date)
    DetailLine(R.string.clinical_exam_names, state.examNames.joinToString(", "))
    DetailLine(R.string.field_note, row.note)
    AttachmentBlock(state.attachment, onDownload, onRetryDownload)
    CostAndSync(row.serviceCost, row.paid, row.syncStatus)
    DocumentViewBlock(
        preview = preview,
        enabled = !preview.loading,
        onView = { onViewExamRequest(row.localId) },
        onRetry = onRetryPreview,
    )
    OutlinedButton(
        onClick = { onShareExamRequest(row.localId) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.document_exam_request_share))
    }
    if (canEmail) {
        OutlinedButton(
            onClick = { onEmailExamRequest(row.localId) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.email_send_action))
        }
    }
}

@Composable
private fun DocumentViewBlock(
    preview: DocumentPreviewState,
    enabled: Boolean,
    onView: () -> Unit,
    onRetry: () -> Unit,
) {
    if (preview.loading) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.document_generating),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        return
    }
    OutlinedButton(
        onClick = onView,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.clinical_document_view_pdf))
    }
    preview.errorRes?.let { errorRes ->
        Text(
            stringResource(errorRes),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.retry))
        }
    }
}

@Composable
private fun AttachmentBlock(
    attachment: AttachmentUiState,
    onDownload: () -> Unit,
    onRetryDownload: () -> Unit,
) {
    val context = LocalContext.current
    var viewerMissing by remember { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.clinical_exam_attachment))
    val file = attachment.file
    when {
        file != null -> {
            Text(attachment.fileName ?: file.name, style = MaterialTheme.typography.bodySmall)
            if (attachment.isImage) {
                AsyncImage(
                    model = file,
                    contentDescription = attachment.fileName ?: file.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                )
            }
            OutlinedButton(
                onClick = { viewerMissing = !openAttachment(context, file) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.clinical_attachment_open))
            }
            if (viewerMissing) {
                Text(
                    stringResource(R.string.clinical_attachment_no_viewer),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        attachment.downloading -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.clinical_attachment_downloading),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        attachment.pendingUpload -> Text(
            stringResource(R.string.clinical_attachment_pending),
            style = MaterialTheme.typography.bodySmall,
        )
        attachment.fileName == null -> Text(
            stringResource(R.string.clinical_attachment_none),
            style = MaterialTheme.typography.bodySmall,
        )
        attachment.canDownload -> OutlinedButton(
            onClick = if (attachment.error != null) onRetryDownload else onDownload,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (attachment.error != null) {
                        R.string.clinical_attachment_retry
                    } else {
                        R.string.clinical_attachment_download
                    },
                ),
            )
        }
        else -> Text(attachment.fileName, style = MaterialTheme.typography.bodySmall)
    }
    attachment.error?.let { message ->
        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DetailHeader(kind: String, title: String) {
    Text(kind, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Text(
        title.ifBlank { stringResource(R.string.clinical_detail_title) },
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun DetailLine(labelRes: Int, value: String?) {
    if (value.isNullOrBlank()) return
    Text("${stringResource(labelRes)}: $value", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun CostAndSync(cost: String?, paid: Boolean, syncStatus: SyncStatus) {
    if (!cost.isNullOrBlank()) {
        Text(
            stringResource(
                if (paid) R.string.clinical_cost_paid else R.string.clinical_cost,
                cost,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    syncLabel(syncStatus)?.let { label ->
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            color = if (syncStatus == SyncStatus.FAILED_CONFLICT) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.tertiary
            },
        )
    }
}

@Composable
private fun examTypeLabel(examType: String): String = when (examType) {
    EXAM_TYPE_REQUEST -> stringResource(R.string.clinical_exam_request)
    EXAM_TYPE_ANNEX -> stringResource(R.string.clinical_exam_annex)
    else -> stringResource(R.string.clinical_exam_collect)
}
