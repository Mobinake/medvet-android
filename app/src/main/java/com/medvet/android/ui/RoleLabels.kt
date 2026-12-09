package com.medvet.android.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.medvet.android.R
import com.medvet.android.domain.model.UserRole

@StringRes
fun UserRole?.labelRes(): Int = when (this) {
    UserRole.ADMIN -> R.string.role_admin
    UserRole.ADMINISTRACION -> R.string.role_administracion
    UserRole.VETERINARIO -> R.string.role_veterinario
    UserRole.RECEPCION -> R.string.role_recepcion
    null -> R.string.error_generic
}

@Composable
fun UserRole?.label(): String = stringResource(labelRes())
