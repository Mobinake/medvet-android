package com.medvet.android.core.session

import kotlinx.coroutines.flow.StateFlow

interface AuthGateway {
    val state: StateFlow<SessionState>

    suspend fun bootstrap()

    suspend fun login(username: String, password: String): Result<Unit>

    suspend fun logout()

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit>

    suspend fun refreshProfile()

    suspend fun overrideServerUrl(url: String): Boolean
}
