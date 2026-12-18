package com.medvet.android.core.session

import kotlinx.coroutines.flow.StateFlow

data class SignupData(
    val username: String,
    val password: String,
    val email: String?,
    val fullName: String,
    val clinicName: String,
)

interface AuthGateway {
    val state: StateFlow<SessionState>

    suspend fun bootstrap()

    suspend fun login(username: String, password: String): Result<Unit>

    suspend fun signupOpen(): Result<Boolean>

    suspend fun signup(data: SignupData): Result<Unit>

    suspend fun logout()

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit>

    suspend fun refreshProfile()

    suspend fun overrideServerUrl(url: String): Boolean
}
