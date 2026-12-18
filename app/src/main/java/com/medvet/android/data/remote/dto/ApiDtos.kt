package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginRequestDto(val username: String, val password: String)

@Serializable
data class SignupStatusDto(@SerialName("signup_open") val signupOpen: Boolean = false)

@Serializable
data class SignupRequestDto(
    val username: String,
    val password: String,
    val email: String? = null,
    @SerialName("full_name") val fullName: String = "",
    @SerialName("clinic_name") val clinicName: String,
)

@Serializable
data class RefreshRequestDto(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class ChangePasswordRequestDto(
    @SerialName("current_password") val currentPassword: String,
    @SerialName("new_password") val newPassword: String,
)

@Serializable
data class UserDto(
    val id: Int,
    val username: String,
    val email: String? = null,
    @SerialName("full_name") val fullName: String = "",
    val role: String,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("inactive_username") val inactiveUsername: String? = null,
)

@Serializable
data class MeDto(
    val id: Int,
    val username: String,
    val email: String? = null,
    @SerialName("full_name") val fullName: String = "",
    val role: String,
    @SerialName("is_active") val isActive: Boolean = true,
    val permissions: List<String> = emptyList(),
)

@Serializable
data class TokenResponseDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("expires_in") val expiresIn: Int = 0,
    val user: UserDto,
)

@Serializable
data class UserPageDto(
    val items: List<UserDto>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

@Serializable
data class UserCreateDto(
    val username: String,
    val password: String,
    val email: String? = null,
    @SerialName("full_name") val fullName: String = "",
    val role: String,
)

@Serializable
data class UserUpdateDto(
    val username: String? = null,
    val email: String? = null,
    @SerialName("full_name") val fullName: String? = null,
    val role: String? = null,
)

@Serializable
data class AdminPasswordDto(@SerialName("new_password") val newPassword: String)

/**
 * why: `smtp_password` viaja aparte de `smtp_password_configured`; el servidor nunca devuelve la
 * contraseña, solo si hay una guardada — #144
 */
@Serializable
data class ClinicConfigDto(
    @SerialName("currency_symbol") val currencySymbol: String,
    val pagination: Int,
    @SerialName("document_footer") val documentFooter: String,
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("commercial_name") val commercialName: String = "",
    @SerialName("legal_name") val legalName: String = "",
    @SerialName("tax_id") val taxId: String = "",
    val address: String = "",
    val phone: String = "",
    val whatsapp: String = "",
    @SerialName("contact_email") val contactEmail: String = "",
    @SerialName("bank_name") val bankName: String = "",
    @SerialName("bank_account_name") val bankAccountName: String = "",
    @SerialName("bank_account_number") val bankAccountNumber: String = "",
    @SerialName("bank_iban") val bankIban: String = "",
    @SerialName("bank_alias") val bankAlias: String = "",
    @SerialName("smtp_host") val smtpHost: String? = null,
    @SerialName("smtp_port") val smtpPort: Int? = null,
    @SerialName("smtp_encryption") val smtpEncryption: String = "none",
    @SerialName("smtp_user") val smtpUser: String? = null,
    @SerialName("smtp_password_configured") val smtpPasswordConfigured: Boolean = false,
    @SerialName("smtp_from_email") val smtpFromEmail: String? = null,
    @SerialName("smtp_reply_to_email") val smtpReplyToEmail: String? = null,
)

@Serializable
data class ClinicConfigUpdateDto(
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    val pagination: Int? = null,
    @SerialName("document_footer") val documentFooter: String? = null,
    @SerialName("commercial_name") val commercialName: String = "",
    @SerialName("legal_name") val legalName: String = "",
    @SerialName("tax_id") val taxId: String = "",
    val address: String = "",
    val phone: String = "",
    val whatsapp: String = "",
    @SerialName("contact_email") val contactEmail: String = "",
    @SerialName("bank_name") val bankName: String = "",
    @SerialName("bank_account_name") val bankAccountName: String = "",
    @SerialName("bank_account_number") val bankAccountNumber: String = "",
    @SerialName("bank_iban") val bankIban: String = "",
    @SerialName("bank_alias") val bankAlias: String = "",
)

/**
 * PATCH exclusivo de los campos SMTP. Va separado de [ClinicConfigUpdateDto] para que guardar el
 * pie o la moneda no mande `null` en `smtp_*` ni borre la configuración de correo — #144
 */
@Serializable
data class SmtpConfigUpdateDto(
    @SerialName("smtp_host") val smtpHost: String? = null,
    @SerialName("smtp_port") val smtpPort: Int? = null,
    @SerialName("smtp_encryption") val smtpEncryption: String = "none",
    @SerialName("smtp_user") val smtpUser: String? = null,
    @SerialName("smtp_password") val smtpPassword: String? = null,
    @SerialName("smtp_from_email") val smtpFromEmail: String? = null,
    @SerialName("smtp_reply_to_email") val smtpReplyToEmail: String? = null,
)

@Serializable
data class TodoItemDto(
    val key: String,
    val label: String,
    val completed: Boolean = false,
    val blocked: Boolean = false,
    val optional: Boolean = false,
)

@Serializable
data class TodoListDto(val items: List<TodoItemDto> = emptyList())

@Serializable
data class ErrorDto(val detail: String? = null, val code: String? = null)

@Serializable
data class AppointmentDto(
    val id: Int,
    @SerialName("animal_id") val animalId: Int,
    @SerialName("professional_id") val professionalId: Int? = null,
    @SerialName("consultation_type_name") val consultationTypeName: String,
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val status: String,
    val notes: String = "",
    @SerialName("consultation_id") val consultationId: Int? = null,
)

@Serializable
data class AppointmentPageDto(
    val items: List<AppointmentDto>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

/** Respuesta de `POST /appointments/{id}/attend`: la cita y la consulta creadas en una transaccion. */
@Serializable
data class AppointmentAttendDto(
    val appointment: AppointmentDto,
    val consultation: ConsultationDto,
)

@Serializable
data class AppointmentCreateDto(
    @SerialName("animal_id") val animalId: Int,
    @SerialName("professional_id") val professionalId: Int? = null,
    @SerialName("consultation_type_name") val consultationTypeName: String = "Consulta general",
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val notes: String = "",
)

@Serializable
data class AppointmentUpdateDto(
    @SerialName("animal_id") val animalId: Int,
    @SerialName("professional_id") val professionalId: Int? = null,
    @SerialName("consultation_type_name") val consultationTypeName: String,
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    val notes: String,
)

@Serializable
data class AppointmentTransitionDto(val status: String)

@Serializable
data class PulseDto(
    val date: String,
    val counts: Map<String, Int> = emptyMap(),
    val next: List<AppointmentDto> = emptyList(),
)

@Serializable
data class DashboardSummaryDto(
    val date: String,
    val counts: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val blocking: Int = 0,
    val closed: Int = 0,
)

@Serializable
data class AppointmentDeleteResultDto(
    val result: String,
    val appointment: AppointmentDto? = null,
)

@Serializable
data class SearchItemDto(
    val id: Int,
    val type: String,
    val label: String,
    val subtitle: String = "",
)

@Serializable
data class SearchResultDto(
    val q: String = "",
    val clients: List<SearchItemDto> = emptyList(),
    val animals: List<SearchItemDto> = emptyList(),
    val appointments: List<SearchItemDto> = emptyList(),
)

@Serializable
data class WhatsAppReminderDto(
    @SerialName("owner_id") val ownerId: Int,
    @SerialName("owner_name") val ownerName: String,
    val phone: String = "",
    val link: String = "",
    val message: String = "",
    val lines: List<String> = emptyList(),
    val boosters: Int = 0,
    val unpaid: Int = 0,
    val total: Int = 0,
)

@Serializable
data class WhatsAppRemindersDto(
    @SerialName("booster_days") val boosterDays: Int = 0,
    @SerialName("unpaid_days") val unpaidDays: Int = 30,
    val items: List<WhatsAppReminderDto> = emptyList(),
    val boosters: Int = 0,
    val unpaid: Int = 0,
    val clients: Int = 0,
    @SerialName("with_phone") val withPhone: Int = 0,
    @SerialName("without_phone") val withoutPhone: Int = 0,
)
