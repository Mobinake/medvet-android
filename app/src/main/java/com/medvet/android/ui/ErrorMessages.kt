package com.medvet.android.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure

@StringRes
fun Throwable.messageRes(): Int = when (toApiFailure()) {
    is ApiFailure.InvalidCredentials -> R.string.error_credentials
    is ApiFailure.LockedOut -> R.string.error_lockout
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.Network -> R.string.error_network
    else -> R.string.error_generic
}

@Composable
fun Throwable.messageText(): String = when (val failure = toApiFailure()) {
    is ApiFailure.LockedOut -> failure.retryAfterSeconds?.let { seconds ->
        "Demasiados intentos fallidos. Reintentá en $seconds s."
    } ?: stringResource(R.string.error_lockout)
    else -> stringResource(messageRes())
}
