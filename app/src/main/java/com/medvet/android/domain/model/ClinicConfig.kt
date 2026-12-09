package com.medvet.android.domain.model

data class ClinicConfig(
    val currencySymbol: String,
    val pagination: Int,
    val documentFooter: String,
    val logoUrl: String?,
)
