package com.medvet.android.ui

import androidx.annotation.StringRes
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
