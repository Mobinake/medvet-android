package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.domain.model.ClinicConfig
import com.medvet.android.domain.model.ClinicProfile
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ClinicConfigRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun load(): Result<ClinicConfig> = apiCall { api.clinicConfig().toDomain() }

    suspend fun update(
        currencySymbol: String,
        pagination: Int,
        documentFooter: String,
        profile: ClinicProfile = ClinicProfile(),
    ): Result<ClinicConfig> = apiCall {
        api.updateClinicConfig(
            ClinicConfigUpdateDto(
                currencySymbol = currencySymbol.trim(),
                pagination = pagination,
                documentFooter = documentFooter,
                commercialName = profile.commercialName.trim(),
                legalName = profile.legalName.trim(),
                taxId = profile.taxId.trim(),
                address = profile.address.trim(),
                phone = profile.phone.trim(),
                whatsapp = profile.whatsApp.trim(),
                contactEmail = profile.contactEmail.trim(),
                bankName = profile.bankName.trim(),
                bankAccountName = profile.bankAccountName.trim(),
                bankAccountNumber = profile.bankAccountNumber.trim(),
                bankIban = profile.bankIban.trim(),
                bankAlias = profile.bankAlias.trim(),
            ),
        ).toDomain()
    }

    private fun ClinicConfigDto.toDomain(): ClinicConfig = ClinicConfig(
        currencySymbol = currencySymbol,
        pagination = pagination,
        documentFooter = documentFooter,
        logoUrl = logoUrl,
        profile = ClinicProfile(
            commercialName = commercialName,
            legalName = legalName,
            taxId = taxId,
            address = address,
            phone = phone,
            whatsApp = whatsapp,
            contactEmail = contactEmail,
            bankName = bankName,
            bankAccountName = bankAccountName,
            bankAccountNumber = bankAccountNumber,
            bankIban = bankIban,
            bankAlias = bankAlias,
        ),
    )

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
}
