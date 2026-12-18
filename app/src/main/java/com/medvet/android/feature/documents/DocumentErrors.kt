package com.medvet.android.feature.documents

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.documents.DocumentTooLargeException
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure

@StringRes
fun documentErrorRes(error: Throwable): Int {
    if (error is DocumentTooLargeException) return R.string.documents_error_too_large
    return when (val failure = error.toApiFailure()) {
        is ApiFailure.Network -> R.string.documents_error_offline
        is ApiFailure.Validation -> when (failure.code) {
            "DOCUMENT_INVALID" -> R.string.documents_error_invalid
            "TEMPLATE_INVALID" -> R.string.documents_error_template_invalid
            else -> R.string.error_validation
        }
        is ApiFailure.Conflict -> R.string.error_conflict
        is ApiFailure.Forbidden -> R.string.error_forbidden
        is ApiFailure.Unauthorized -> R.string.error_credentials
        is ApiFailure.NotFound -> R.string.error_not_found
        is ApiFailure.BadRequest -> R.string.error_bad_request
        is ApiFailure.Server -> if (failure.statusCode == 413) {
            R.string.documents_error_too_large
        } else {
            R.string.error_generic
        }
        else -> R.string.error_generic
    }
}

@StringRes
fun templateErrorRes(error: Throwable): Int = when (val failure = error.toApiFailure()) {
    is ApiFailure.Network -> R.string.templates_error_offline
    is ApiFailure.Validation -> when (failure.code) {
        "TEMPLATE_INVALID" -> R.string.templates_error_invalid
        else -> R.string.error_validation
    }
    is ApiFailure.Conflict -> R.string.error_conflict
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.NotFound -> R.string.error_not_found
    is ApiFailure.BadRequest -> R.string.error_bad_request
    else -> R.string.error_generic
}
