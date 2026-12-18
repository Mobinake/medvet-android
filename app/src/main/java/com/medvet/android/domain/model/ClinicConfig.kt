package com.medvet.android.domain.model

data class ClinicProfile(
    val commercialName: String = "",
    val legalName: String = "",
    val taxId: String = "",
    val address: String = "",
    val phone: String = "",
    val whatsApp: String = "",
    val contactEmail: String = "",
    val bankName: String = "",
    val bankAccountName: String = "",
    val bankAccountNumber: String = "",
    val bankIban: String = "",
    val bankAlias: String = "",
) {
    val displayName: String
        get() = commercialName.trim().ifBlank { legalName.trim() }
}

data class ClinicConfig(
    val currencySymbol: String,
    val pagination: Int,
    val documentFooter: String,
    val logoUrl: String?,
    val profile: ClinicProfile = ClinicProfile(),
)
