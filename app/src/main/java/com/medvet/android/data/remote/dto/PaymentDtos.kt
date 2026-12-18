package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Contrato 2.13: importes como string con 2 decimales, fechas ISO-8601 — #14

@Serializable
data class PaymentMethodDto(val id: Int, val name: String)

@Serializable
data class PaymentMethodWriteDto(val name: String)

@Serializable
data class UnpaidServiceDto(
    @SerialName("service_id") val serviceId: Int,
    @SerialName("service_type") val serviceType: String,
    val date: String,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("animal_name") val animalName: String = "",
    @SerialName("client_id") val clientId: Int,
    @SerialName("client_name") val clientName: String = "",
    @SerialName("service_cost") val serviceCost: String = "0.00",
    @SerialName("payment_id") val paymentId: Int? = null,
    val installment: Int? = null,
    @SerialName("paid_installments") val paidInstallments: Int = 0,
)

@Serializable
data class PaymentRowDto(
    val id: Int,
    @SerialName("payment_method_id") val paymentMethodId: Int,
    @SerialName("payment_method_name") val paymentMethodName: String = "",
    val date: String,
    val amount: String = "0.00",
    val reference: String = "",
)

@Serializable
data class PaymentAdjustmentDto(
    val id: Int,
    val description: String = "",
    val amount: String = "0.00",
)

@Serializable
data class PaymentServiceDto(
    val id: Int,
    @SerialName("service_type") val serviceType: String,
    val date: String,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("animal_name") val animalName: String = "",
    @SerialName("service_cost") val serviceCost: String = "0.00",
)

@Serializable
data class InvoiceLineDto(
    val id: Int = 0,
    val description: String = "",
    val quantity: String = "1.00",
    @SerialName("unit_price") val unitPrice: String = "0.00",
    @SerialName("total_price") val totalPrice: String = "0.00",
)

@Serializable
data class InvoiceDto(
    val id: Int,
    @SerialName("serie_id") val serieId: Int = 0,
    val number: String = "",
    val date: String = "",
    @SerialName("client_id") val clientId: Int? = null,
    @SerialName("client_name") val clientName: String = "",
    @SerialName("client_cedula") val clientCedula: String = "",
    @SerialName("client_address") val clientAddress: String = "",
    @SerialName("total_amount") val totalAmount: String = "0.00",
    @SerialName("tax_amount") val taxAmount: String = "0.00",
    @SerialName("exempt_amount") val exemptAmount: String = "0.00",
    @SerialName("payment_method") val paymentMethod: String = "",
    val notes: String = "",
    val lines: List<InvoiceLineDto> = emptyList(),
)

@Serializable
data class PaymentRegisterDto(
    val id: Int,
    @SerialName("client_id") val clientId: Int? = null,
    @SerialName("client_name") val clientName: String = "",
    val installment: Int = 1,
    @SerialName("discount_or_increase") val discountOrIncrease: String? = null,
    val adjustments: List<PaymentAdjustmentDto> = emptyList(),
    val total: String = "0.00",
    @SerialName("paid_amount") val paidAmount: String = "0.00",
    @SerialName("pending_amount") val pendingAmount: String = "0.00",
    @SerialName("installment_value") val installmentValue: String = "0.00",
    @SerialName("installment_values") val installmentValues: List<String> = emptyList(),
    val note: String = "",
    @SerialName("fully_paid") val fullyPaid: Boolean = false,
    val invoice: InvoiceDto? = null,
    @SerialName("invoice_pending_timbrado") val invoicePendingTimbrado: Boolean = false,
    val payments: List<PaymentRowDto> = emptyList(),
    val services: List<PaymentServiceDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class PaymentRowWriteDto(
    @SerialName("payment_method_id") val paymentMethodId: Int,
    val date: String,
    val amount: String? = null,
    val reference: String = "",
)

@Serializable
data class PaymentAdjustmentWriteDto(
    val description: String,
    val amount: String,
)

@Serializable
data class PaymentCreateDto(
    @SerialName("service_ids") val serviceIds: List<Int>,
    val installment: Int = 1,
    @SerialName("discount_or_increase") val discountOrIncrease: String? = null,
    val adjustments: List<PaymentAdjustmentWriteDto> = emptyList(),
    val note: String = "",
    val payments: List<PaymentRowWriteDto> = emptyList(),
)

@Serializable
data class PaymentUpdateDto(
    val note: String? = null,
    val payments: List<PaymentRowWriteDto>? = null,
)

@Serializable
data class InvoiceSerieDto(
    val id: Int,
    val timbrado: String,
    val serie: String,
    val name: String,
    @SerialName("start_number") val startNumber: Int = 0,
    @SerialName("current_number") val currentNumber: Int = 0,
    @SerialName("valid_from") val validFrom: String = "",
    @SerialName("valid_until") val validUntil: String = "",
    val active: Boolean = true,
    @SerialName("is_placeholder") val isPlaceholder: Boolean = false,
    @SerialName("created_by_id") val createdById: Int? = null,
)

@Serializable
data class InvoiceSerieWriteDto(
    val timbrado: String,
    val serie: String,
    val name: String,
    @SerialName("start_number") val startNumber: Int = 0,
    @SerialName("current_number") val currentNumber: Int? = null,
    @SerialName("valid_from") val validFrom: String,
    @SerialName("valid_until") val validUntil: String,
    val active: Boolean = true,
)

/**
 * why: el Json de la app serializa `explicitNulls`, y el PATCH de serie rechaza con 422 un `null`
 * en las columnas `nullable=False` del servidor; el ViewModel exige `currentNumber` al editar para
 * que el cuerpo nunca lo lleve nulo — #73
 */
@Serializable
data class InvoiceSeriePatchDto(
    val timbrado: String? = null,
    val serie: String? = null,
    val name: String? = null,
    @SerialName("start_number") val startNumber: Int? = null,
    @SerialName("current_number") val currentNumber: Int? = null,
    @SerialName("valid_from") val validFrom: String? = null,
    @SerialName("valid_until") val validUntil: String? = null,
    val active: Boolean? = null,
)
