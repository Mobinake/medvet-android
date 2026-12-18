package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.DocumentsApi
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.remote.dto.TemplateRenderDto
import com.medvet.android.data.remote.dto.TemplateUpdateDto
import com.medvet.android.data.remote.dto.TemplateWriteDto
import com.medvet.android.di.IoDispatcher
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val TEMPLATE_KIND_TEXT = "text"
const val TEMPLATE_KIND_FILE_DESCRIPTOR = "file_descriptor"

data class TemplateDraft(
    val name: String,
    val description: String? = null,
    val kind: String = TEMPLATE_KIND_TEXT,
    val text: String? = null,
    val required: Boolean = false,
    val hasExpiryDate: Boolean = false,
) {
    fun toWriteDto(): TemplateWriteDto = TemplateWriteDto(
        name = name.trim(),
        description = description?.trim()?.takeIf { it.isNotBlank() },
        kind = kind,
        text = if (kind == TEMPLATE_KIND_TEXT) text?.trim() else null,
        required = required,
        hasExpiryDate = hasExpiryDate,
    )

    fun toUpdateDto(): TemplateUpdateDto = TemplateUpdateDto(
        name = name.trim(),
        description = description?.trim()?.takeIf { it.isNotBlank() },
        kind = kind,
        text = if (kind == TEMPLATE_KIND_TEXT) text?.trim() else null,
        required = required,
        hasExpiryDate = hasExpiryDate,
    )
}

/** Plantillas documentales online-only (contrato 2.15) — #146. */
@Singleton
class TemplatesRepository @Inject constructor(
    private val api: DocumentsApi,
    @IoDispatcher private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun list(kind: String? = null, query: String? = null): Result<List<TemplateDto>> =
        withContext(dispatcher) {
            runApi { api.templates(query = query?.trim()?.takeIf { it.isNotBlank() }, kind = kind, limit = 200, offset = 0).items }
        }

    suspend fun create(draft: TemplateDraft): Result<TemplateDto> = withContext(dispatcher) {
        runApi { api.createTemplate(UUID.randomUUID().toString(), draft.toWriteDto()) }
    }

    suspend fun update(id: Int, draft: TemplateDraft): Result<TemplateDto> = withContext(dispatcher) {
        runApi { api.updateTemplate(id, UUID.randomUUID().toString(), draft.toUpdateDto()) }
    }

    suspend fun delete(id: Int): Result<Unit> = withContext(dispatcher) {
        runApi { api.deleteTemplate(id) }
    }

    suspend fun render(id: Int, animalId: Int?, clientId: Int?): Result<TemplateRenderDto> =
        withContext(dispatcher) {
            runApi { api.renderTemplate(id, animalId = animalId, clientId = clientId) }
        }

    private inline fun <T> runApi(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Result.failure(error.toApiFailure())
    }
}
