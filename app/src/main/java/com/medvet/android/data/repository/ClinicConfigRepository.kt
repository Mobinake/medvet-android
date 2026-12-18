package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.ClinicConfigDto
import com.medvet.android.data.remote.dto.ClinicConfigUpdateDto
import com.medvet.android.data.remote.dto.SmtpConfigUpdateDto
import com.medvet.android.data.remote.dto.SmtpTestDto
import com.medvet.android.domain.model.ClinicConfig
import com.medvet.android.domain.model.ClinicProfile
import com.medvet.android.domain.model.SmtpSettingsDraft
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

    /**
     * Guarda solo los campos SMTP. Los textos vacíos viajan como `null` (el servidor los limpia) y
     * la contraseña vacía viaja como `null` para no borrar la guardada; borrarla es explícito — #144
     */
    suspend fun updateSmtp(draft: SmtpSettingsDraft): Result<ClinicConfig> = apiCall {
        api.updateSmtpConfig(
            SmtpConfigUpdateDto(
                smtpHost = draft.host.trim().ifBlank { null },
                smtpPort = draft.port,
                smtpEncryption = draft.encryption,
                smtpUser = draft.user.trim().ifBlank { null },
                smtpPassword = when {
                    draft.clearPassword -> ""
                    draft.password.isNotBlank() -> draft.password
                    else -> null
                },
                smtpFromEmail = draft.fromEmail.trim().ifBlank { null },
                smtpReplyToEmail = draft.replyToEmail.trim().ifBlank { null },
            ),
        ).toDomain()
    }

    suspend fun testSmtp(toEmail: String? = null): Result<Unit> = apiCall {
        api.testSmtp(SmtpTestDto(toEmail?.trim()?.ifBlank { null })).also {
            check(it.status == "sent") { "El correo de prueba no se pudo enviar." }
        }
        Unit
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
        smtpHost = smtpHost,
        smtpPort = smtpPort,
        smtpEncryption = smtpEncryption,
        smtpUser = smtpUser,
        smtpPasswordConfigured = smtpPasswordConfigured,
        smtpFromEmail = smtpFromEmail,
        smtpReplyToEmail = smtpReplyToEmail,
    )

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
}
