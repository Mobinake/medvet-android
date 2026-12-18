package com.medvet.android.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure

@StringRes
fun Throwable.messageRes(): Int = when (val failure = toApiFailure()) {
    is ApiFailure.InvalidCredentials -> R.string.error_credentials
    is ApiFailure.LockedOut -> R.string.error_lockout
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.SignupClosed -> R.string.error_signup_closed
    is ApiFailure.BadRequest -> R.string.error_bad_request
    is ApiFailure.NotFound -> R.string.error_not_found
    is ApiFailure.Conflict -> when (failure.code) {
        "SMTP_NOT_CONFIGURED" -> R.string.error_smtp_not_configured
        "PAYMENT_ALREADY_SETTLED" -> R.string.payment_error_already_settled
        "INVOICING_NO_SERIE" -> R.string.payment_error_no_serie
        "INVOICING_SERIE_IN_USE" -> R.string.invoicing_error_serie_in_use
        "INSUFFICIENT_STOCK" -> R.string.stock_error_insufficient_stock
        "CONFLICT_APPOINTMENT_OVERLAP" -> R.string.appointment_overlap
        else -> R.string.error_conflict
    }
    is ApiFailure.Validation -> when (failure.code) {
        "PAYMENT_INVALID" -> R.string.payment_error_invalid
        "INVOICING_NUMBER_REGRESSION" -> R.string.invoicing_error_number_regression
        "INVALID_STOCK_MOVEMENT" -> R.string.stock_error_invalid_movement
        "LOT_REQUIRED" -> R.string.stock_error_lot_required
        else -> R.string.error_validation
    }
    is ApiFailure.Server -> when (failure.code) {
        "SMTP_SEND_FAILED" -> R.string.error_smtp_send_failed
        else -> R.string.error_generic
    }
    is ApiFailure.Network -> R.string.error_network
    else -> R.string.error_generic
}

fun failureDetail(failure: ApiFailure): String? = when (failure) {
    is ApiFailure.Forbidden -> failure.detail
    is ApiFailure.SignupClosed -> failure.detail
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
    return when (failure) {
        is ApiFailure.LockedOut -> failure.retryAfterSeconds?.let { seconds ->
            stringResource(R.string.error_lockout_cooldown, seconds)
        } ?: stringResource(R.string.error_lockout)
        else -> stringResource(messageRes())
    }
}
