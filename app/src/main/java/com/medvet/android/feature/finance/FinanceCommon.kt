package com.medvet.android.feature.finance

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure

/** Rango que acepta el servidor para `year` en los endpoints de finanzas (contrato 2.15). */
const val MIN_FINANCE_YEAR = 2000
const val MAX_FINANCE_YEAR = 2100

@StringRes
fun financeErrorRes(error: Throwable): Int = when (val failure = error.toApiFailure()) {
    is ApiFailure.Network -> R.string.finance_error_offline
    is ApiFailure.Conflict -> R.string.error_conflict
    is ApiFailure.Validation -> R.string.error_validation
    is ApiFailure.BadRequest -> R.string.error_bad_request
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.NotFound -> R.string.error_not_found
    else -> R.string.error_generic
}

@StringRes
fun financeMonthLabelRes(month: Int): Int = when (month) {
    1 -> R.string.finance_month_1
    2 -> R.string.finance_month_2
    3 -> R.string.finance_month_3
    4 -> R.string.finance_month_4
    5 -> R.string.finance_month_5
    6 -> R.string.finance_month_6
    7 -> R.string.finance_month_7
    8 -> R.string.finance_month_8
    9 -> R.string.finance_month_9
    10 -> R.string.finance_month_10
    11 -> R.string.finance_month_11
    else -> R.string.finance_month_12
}
