package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.remote.dto.InvoiceSeriePatchDto
import com.medvet.android.data.remote.dto.InvoiceSerieWriteDto
import com.medvet.android.di.IoDispatcher
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InvoiceSerieDraft(
    val timbrado: String,
    val serie: String,
    val name: String,
    val startNumber: Int,
    val currentNumber: Int?,
    val validFrom: String,
    val validUntil: String,
    val active: Boolean = true,
) {
    fun toWriteDto(): InvoiceSerieWriteDto = InvoiceSerieWriteDto(
        timbrado = timbrado.trim(),
        serie = serie.trim(),
        name = name.trim(),
        startNumber = startNumber,
        currentNumber = currentNumber,
        validFrom = validFrom,
        validUntil = validUntil,
        active = active,
    )

    fun toPatchDto(): InvoiceSeriePatchDto = InvoiceSeriePatchDto(
        timbrado = timbrado.trim(),
        serie = serie.trim(),
        name = name.trim(),
        startNumber = startNumber,
        currentNumber = currentNumber,
        validFrom = validFrom,
        validUntil = validUntil,
        active = active,
    )
}

/**
 * Series de facturacion (timbrado): se gestionan online y solo desde Ajustes.
 * why: la numeracion fiscal es autoridad del servidor; no se cachea ni se encola — #14
 */
@Singleton
class InvoiceSerieRepository @Inject constructor(
    private val api: MedVetApi,
    @IoDispatcher private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun list(): Result<List<InvoiceSerieDto>> = withContext(dispatcher) {
        runApi { api.invoiceSeries() }
    }

    suspend fun create(draft: InvoiceSerieDraft): Result<InvoiceSerieDto> = withContext(dispatcher) {
        runApi { api.createInvoiceSerie(draft.toWriteDto()) }
    }

    suspend fun update(id: Int, draft: InvoiceSerieDraft): Result<InvoiceSerieDto> =
        withContext(dispatcher) {
            runApi { api.updateInvoiceSerie(id, draft.toPatchDto()) }
        }

    suspend fun delete(id: Int): Result<Unit> = withContext(dispatcher) {
        runApi { api.deleteInvoiceSerie(id) }
    }

    private inline fun <T> runApi(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
}
