package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.FinanceActivityDto
import com.medvet.android.data.remote.dto.FinanceSummaryDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Lectura de finanzas anuales por API.
 *
 * why: los agregados se calculan en el servidor con `Decimal` a partir de los cobros y facturas
 * vigentes; la pantalla es online-only y no cachea en Room — #145
 */
@Singleton
class FinanceRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun activity(year: Int): Result<FinanceActivityDto> = apiCall { api.financeActivity(year) }

    suspend fun summary(year: Int, month: Int): Result<FinanceSummaryDto> =
        apiCall { api.financeSummary(year = year, month = month) }

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
}
