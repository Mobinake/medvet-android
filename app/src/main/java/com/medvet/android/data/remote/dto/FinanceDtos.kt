package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Contrato 2.15: importes como string con 2 decimales, fechas ISO-8601 — #145

@Serializable
data class FinancePeriodDto(
    val year: Int,
    val month: Int,
)

@Serializable
data class TopDebtorDto(
    @SerialName("client_id") val clientId: Int,
    @SerialName("client_name") val clientName: String = "",
    @SerialName("total_debt") val totalDebt: String = "0.00",
    @SerialName("oldest_date") val oldestDate: String = "",
    @SerialName("days_owed") val daysOwed: Int = 0,
    @SerialName("unpaid_count") val unpaidCount: Int = 0,
)

@Serializable
data class FinanceSummaryDto(
    val period: FinancePeriodDto,
    val billed: String = "0.00",
    val collected: String = "0.00",
    val pending: String = "0.00",
    @SerialName("services_count") val servicesCount: Int = 0,
    @SerialName("top_debtors") val topDebtors: List<TopDebtorDto> = emptyList(),
)

@Serializable
data class FinanceMonthDto(
    val month: Int,
    val billed: String = "0.00",
    val collected: String = "0.00",
    val pending: String = "0.00",
    @SerialName("services_count") val servicesCount: Int = 0,
)

@Serializable
data class FinanceActivityDto(
    val year: Int,
    val months: List<FinanceMonthDto> = emptyList(),
)
