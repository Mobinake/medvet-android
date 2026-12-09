package com.medvet.android.core.session

import com.medvet.android.data.remote.dto.MeDto
import com.medvet.android.data.remote.dto.UserDto
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole

sealed interface SessionState {
    data object Loading : SessionState

    data object LoggedOut : SessionState

    data class LoggedIn(val user: UserAccount) : SessionState
}

fun UserDto.toAccount(permissions: Set<String> = emptySet()): UserAccount = UserAccount(
    id = id,
    username = username,
    email = email,
    fullName = fullName,
    role = UserRole.fromWire(role),
    isActive = isActive,
    inactiveUsername = inactiveUsername,
    permissions = permissions,
)

fun MeDto.toAccount(): UserAccount = UserAccount(
    id = id,
    username = username,
    email = email,
    fullName = fullName,
    role = UserRole.fromWire(role),
    isActive = isActive,
    permissions = permissions.toSet(),
)
