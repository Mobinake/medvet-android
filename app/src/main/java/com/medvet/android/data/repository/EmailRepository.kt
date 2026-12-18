package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.EmailLogDto
import com.medvet.android.data.remote.dto.EmailLogPageDto
import com.medvet.android.domain.model.EmailLog
import com.medvet.android.domain.model.EmailLogList
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Envío e historial de correo (contrato 2.15). Es online-only: el log vive en el servidor y no se
 * replica en Room — #144
 */
@Singleton
class EmailRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun send(
        toEmail: String,
        subject: String,
        body: String,
        kind: String = EmailLog.KIND_NOTICE,
        attachment: File? = null,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): Result<EmailLog> = apiCall {
        api.sendEmail(
            idempotencyKey = idempotencyKey,
            toEmail = toEmail.trim().textPart(),
            subject = subject.trim().textPart(),
            body = body.textPart(),
            kind = kind.textPart(),
            file = attachment?.let { file ->
                val mime = if (file.extension.equals("pdf", ignoreCase = true)) {
                    "application/pdf"
                } else {
                    "application/octet-stream"
                }
                MultipartBody.Part.createFormData(
                    "file",
                    file.name,
                    file.asRequestBody(mime.toMediaType()),
                )
            },
        ).toDomain()
    }

    suspend fun history(
        status: String? = null,
        kind: String? = null,
        limit: Int = DEFAULT_LIMIT,
        offset: Int = 0,
    ): Result<EmailLogList> = apiCall {
        api.emails(
            status = status?.takeIf { it.isNotBlank() },
            kind = kind?.takeIf { it.isNotBlank() },
            limit = limit.coerceIn(1, MAX_LIMIT),
            offset = offset.coerceAtLeast(0),
        ).toDomain()
    }

    private fun String.textPart(): RequestBody = toRequestBody(TEXT_PLAIN)

    private fun EmailLogDto.toDomain(): EmailLog = EmailLog(
        id = id,
        toEmail = toEmail,
        subject = subject,
        body = body,
        kind = kind,
        status = status,
        error = error,
        attachmentName = attachmentName,
        sentAt = sentAt,
        createdAt = createdAt,
    )

    private fun EmailLogPageDto.toDomain(): EmailLogList = EmailLogList(
        items = items.map { it.toDomain() },
        total = total,
        limit = limit,
        offset = offset,
    )

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }

    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 200
        private val TEXT_PLAIN = "text/plain".toMediaType()
    }
}
