package com.medvet.android.feature.payments

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure

/** Mensajes especificos para los codigos de dominio del contrato 2.13 (#14). */
@StringRes
fun paymentErrorRes(error: Throwable): Int = when (val failure = error.toApiFailure()) {
    is ApiFailure.Network -> R.string.payment_error_offline
    is ApiFailure.Conflict -> when (failure.code) {
        "PAYMENT_ALREADY_SETTLED" -> R.string.payment_error_already_settled
        "INVOICING_NO_SERIE" -> R.string.payment_error_no_serie
        "INVOICING_SERIE_IN_USE" -> R.string.invoicing_error_serie_in_use
        else -> R.string.error_conflict
    }
    is ApiFailure.Validation -> when (failure.code) {
        "PAYMENT_INVALID" -> R.string.payment_error_invalid
        "INVOICING_NUMBER_REGRESSION" -> R.string.invoicing_error_number_regression
        else -> R.string.error_validation
    }
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.NotFound -> R.string.error_not_found
    is ApiFailure.BadRequest -> R.string.error_bad_request
    else -> R.string.error_generic
}

@StringRes
fun serviceTypeLabelRes(serviceType: String): Int = when (serviceType) {
    "consultation" -> R.string.clinical_kind_consultation
    "vaccine" -> R.string.clinical_kind_vaccine
    "exam" -> R.string.clinical_kind_exam
    else -> R.string.clinical_kind_consultation
}
