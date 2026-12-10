package com.medvet.android.feature.clinical

import com.medvet.android.core.attachments.attachmentMimeType
import com.medvet.android.core.attachments.isImageAttachment
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.local.ConsultationEntity
import com.medvet.android.data.local.ExamEntity
import com.medvet.android.data.local.VaccineEntity
import java.io.File

/** Estado del panel de detalle clinico abierto desde la historia del animal. */
sealed interface ClinicalDetailUiState {
    data object Hidden : ClinicalDetailUiState

    data object Loading : ClinicalDetailUiState

    data class Failed(val message: String) : ClinicalDetailUiState

    data class Consultation(val row: ConsultationEntity) : ClinicalDetailUiState

    data class Vaccine(val row: VaccineEntity) : ClinicalDetailUiState

    data class Exam(
        val row: ExamEntity,
        val examNames: List<String>,
        val attachment: AttachmentUiState,
    ) : ClinicalDetailUiState
}

/** Adjunto disponible para el examen: local recien elegido, cacheado o pendiente de descargar. */
data class AttachmentUiState(
    val fileName: String? = null,
    val mimeType: String? = null,
    val file: File? = null,
    val serverId: Int? = null,
    val downloading: Boolean = false,
    val pendingUpload: Boolean = false,
    val error: String? = null,
) {
    val isImage: Boolean get() = isImageAttachment(mimeType)

    val canDownload: Boolean
        get() = file == null && !downloading && !pendingUpload && fileName != null && serverId != null
}

internal const val ATTACHMENT_MISSING_MESSAGE = "El examen no tiene adjunto en el servidor."
internal const val ATTACHMENT_OFFLINE_MESSAGE = "Sin conexión con el servidor."
internal const val ATTACHMENT_GENERIC_MESSAGE = "No se pudo descargar el adjunto."

internal fun attachmentErrorMessage(error: Throwable): String = when (error.toApiFailure()) {
    is ApiFailure.NotFound -> ATTACHMENT_MISSING_MESSAGE
    is ApiFailure.Unauthorized -> "Sesión vencida. Volvé a iniciar sesión."
    is ApiFailure.Network -> ATTACHMENT_OFFLINE_MESSAGE
    else -> error.message?.takeIf { it.isNotBlank() } ?: ATTACHMENT_GENERIC_MESSAGE
}

/** Resuelve el adjunto visible del examen priorizando la copia local sobre la remota. */
internal fun attachmentState(
    exam: ExamEntity,
    cached: (Int) -> File?,
): AttachmentUiState {
    val localPath = exam.attachmentLocalPath
    if (!localPath.isNullOrBlank()) {
        val file = File(localPath)
        if (file.isFile) {
            return AttachmentUiState(
                fileName = exam.attachmentName ?: file.name,
                mimeType = attachmentMimeType(null, file.name),
                file = file,
            )
        }
    }
    val serverId = exam.serverId
    if (serverId != null && !exam.attachmentUrl.isNullOrBlank()) {
        val cachedFile = cached(serverId)
        return AttachmentUiState(
            fileName = exam.attachmentName ?: cachedFile?.name,
            mimeType = attachmentMimeType(null, exam.attachmentName ?: cachedFile?.name),
            file = cachedFile,
            serverId = serverId,
        )
    }
    val name = exam.attachmentName
    return if (!name.isNullOrBlank()) {
        AttachmentUiState(
            fileName = name,
            mimeType = attachmentMimeType(null, name),
            serverId = serverId,
            // why: el adjunto local todavia no subio, no hay nada que descargar — #49
            pendingUpload = !exam.attachmentUploaded,
        )
    } else {
        AttachmentUiState()
    }
}
