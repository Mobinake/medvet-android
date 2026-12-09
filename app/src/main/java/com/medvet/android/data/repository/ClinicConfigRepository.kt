package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.domain.model.ClinicConfig
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ClinicConfigRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun load(): Result<ClinicConfig> = apiCall { api.clinicConfig().toDomain() }

    suspend fun update(
        currencySymbol: String,
        pagination: Int,
        documentFooter: String,
    ): Result<ClinicConfig> = apiCall {
        api.updateClinicConfig(
            ClinicConfigUpdateDto(
                currencySymbol = currencySymbol.trim(),
                pagination = pagination,
                documentFooter = documentFooter,
            ),
        ).toDomain()
    }

    private fun ClinicConfigDto.toDomain(): ClinicConfig = ClinicConfig(
        currencySymbol = currencySymbol,
        pagination = pagination,
        documentFooter = documentFooter,
        logoUrl = logoUrl,
    )

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
}
