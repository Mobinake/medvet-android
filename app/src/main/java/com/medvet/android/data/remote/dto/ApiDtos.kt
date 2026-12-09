package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginRequestDto(val username: String, val password: String)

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

@Serializable
data class ClinicConfigDto(
    @SerialName("currency_symbol") val currencySymbol: String,
    val pagination: Int,
    @SerialName("document_footer") val documentFooter: String,
    @SerialName("logo_url") val logoUrl: String? = null,
)

@Serializable
data class ClinicConfigUpdateDto(
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    val pagination: Int? = null,
    @SerialName("document_footer") val documentFooter: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
)

@Serializable
data class ErrorDto(val detail: String? = null, val code: String? = null)
