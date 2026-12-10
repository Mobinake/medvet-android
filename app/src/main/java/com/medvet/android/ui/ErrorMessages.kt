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
    is ApiFailure.BadRequest -> R.string.error_bad_request
    is ApiFailure.NotFound -> R.string.error_not_found
    is ApiFailure.Conflict -> R.string.error_conflict
    is ApiFailure.Validation -> R.string.error_validation
    is ApiFailure.Network -> R.string.error_network
    else -> R.string.error_generic
}

fun failureDetail(failure: ApiFailure): String? = when (failure) {
    is ApiFailure.Forbidden -> failure.detail
    is ApiFailure.BadRequest -> failure.detail
    is ApiFailure.NotFound -> failure.detail
    is ApiFailure.Conflict -> failure.detail
    is ApiFailure.Validation -> failure.detail
    is ApiFailure.Server -> failure.detail
    else -> null
}

fun Throwable.failureDetail(): String? = failureDetail(toApiFailure())

@Composable
fun Throwable.messageText(): String {
    val failure = toApiFailure()
    failureDetail(failure)?.let { return it }
    return when (failure) {
        is ApiFailure.LockedOut -> failure.retryAfterSeconds?.let { seconds ->
            "Demasiados intentos fallidos. Reintentá en $seconds s."
        } ?: stringResource(R.string.error_lockout)
        else -> stringResource(messageRes())
    }
}
