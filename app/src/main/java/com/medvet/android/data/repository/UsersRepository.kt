package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.toAccount
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.AdminPasswordDto
import com.medvet.android.data.remote.dto.UserCreateDto
import com.medvet.android.data.remote.dto.UserUpdateDto
import com.medvet.android.domain.model.UserAccount
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsersRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun list(query: String, includeInactive: Boolean): Result<List<UserAccount>> =
        apiCall {
            api.users(
                query = query.trim().ifBlank { null },
                includeInactive = if (includeInactive) 1 else null,
            ).items.map { it.toAccount() }
        }

    suspend fun create(
        username: String,
        password: String,
        email: String?,
        fullName: String,
        role: String,
    ): Result<UserAccount> = apiCall {
        api.createUser(
            UserCreateDto(
                username = username.trim(),
                password = password,
                email = email?.trim()?.ifBlank { null },
                fullName = fullName.trim(),
                role = role,
            ),
        ).toAccount()
    }

    suspend fun update(
        id: Int,
        email: String?,
        fullName: String,
        role: String,
    ): Result<UserAccount> = apiCall {
        api.updateUser(
            id,
            UserUpdateDto(email = email?.trim()?.ifBlank { null }, fullName = fullName.trim(), role = role),
        ).toAccount()
    }

    suspend fun deactivate(id: Int): Result<Unit> = apiCall { api.deactivateUser(id) }

    suspend fun activate(id: Int): Result<UserAccount> = apiCall { api.activateUser(id).toAccount() }

    suspend fun resetPassword(id: Int, newPassword: String): Result<Unit> =
        apiCall { api.resetUserPassword(id, AdminPasswordDto(newPassword)) }

    private inline fun <T> apiCall(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: Throwable) {
            Result.failure(error.toApiFailure())
        }
}
