package com.medvet.android.feature.stock

import androidx.annotation.StringRes
import com.medvet.android.R
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.PaymentMath
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Mensajes especificos para los codigos de dominio del contrato 2.14 (#16):
 * 409 INSUFFICIENT_STOCK, 422 INVALID_STOCK_MOVEMENT y 422 LOT_REQUIRED.
 */
@StringRes
fun stockErrorRes(error: Throwable): Int = when (val failure = error.toApiFailure()) {
    is ApiFailure.Network -> R.string.stock_error_offline
    is ApiFailure.Conflict -> when (failure.code) {
        "INSUFFICIENT_STOCK" -> R.string.stock_error_insufficient_stock
        else -> R.string.error_conflict
    }
    is ApiFailure.Validation -> when (failure.code) {
        "INVALID_STOCK_MOVEMENT" -> R.string.stock_error_invalid_movement
        "LOT_REQUIRED" -> R.string.stock_error_lot_required
        else -> R.string.error_validation
    }
    is ApiFailure.Forbidden -> R.string.error_forbidden
    is ApiFailure.Unauthorized -> R.string.error_credentials
    is ApiFailure.NotFound -> R.string.error_not_found
    is ApiFailure.BadRequest -> R.string.error_bad_request
    else -> R.string.error_generic
}

/**
 * why: el detalle del 409 de stock ya trae el disponible calculado por el servidor
 * ("Stock insuficiente. Disponible: 3.00, requerido: 5.00."); mostrarlo es mas util que un mensaje
 * generico y evita inventar el numero en la app — #16
 */
fun stockErrorDetail(error: Throwable): String? = when (val failure = error.toApiFailure()) {
    is ApiFailure.Conflict -> failure.detail
    is ApiFailure.Validation -> failure.detail
    is ApiFailure.BadRequest -> failure.detail
    is ApiFailure.Forbidden -> failure.detail
    is ApiFailure.NotFound -> failure.detail
    else -> null
}

@StringRes
fun stockReadErrorRes(error: Throwable, hasCache: Boolean): Int =
    if (error.toApiFailure() is ApiFailure.Network) {
        if (hasCache) R.string.stock_detail_offline_cached else R.string.stock_detail_offline_empty
    } else {
        stockErrorRes(error)
    }

@StringRes
fun movementTypeLabelRes(type: String): Int = when (type) {
    "entry" -> R.string.stock_movement_entry
    "sale" -> R.string.stock_movement_sale
    "adjustment" -> R.string.stock_movement_adjustment
    "loss" -> R.string.stock_movement_loss
    else -> R.string.stock_movement_adjustment
}

/** Cantidad con 2 decimales para mostrar; los importes del contrato ya vienen asi. */
fun stockQuantityLabel(value: String?): String = StockRules.formatQuantity(StockRules.parseQuantity(value))

/** Importe de stock en guaranies con el formato compartido de cobros. */
fun stockPriceLabel(value: String?): String =
    PaymentMath.formatGs(PaymentMath.parseMoney(value))

fun isIsoDate(value: String): Boolean = try {
    LocalDate.parse(value)
    true
} catch (error: DateTimeParseException) {
    false
}
