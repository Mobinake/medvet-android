package com.medvet.android.feature.payments

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
fun paymentReadErrorRes(error: Throwable, hasCache: Boolean): Int =
    if (error.toApiFailure() is ApiFailure.Network) {
        if (hasCache) R.string.payment_unpaid_offline_cached else R.string.payment_unpaid_offline_empty
    } else {
        paymentErrorRes(error)
    }

@StringRes
fun serviceTypeLabelRes(serviceType: String): Int = when (serviceType) {
    "consultation" -> R.string.clinical_kind_consultation
    "vaccine" -> R.string.clinical_kind_vaccine
    "exam" -> R.string.clinical_kind_exam
    else -> R.string.clinical_kind_consultation
}

/** Arma el texto del comprobante para WhatsApp: una linea por dato, sin lineas vacias. */
fun receiptText(lines: List<String>): String =
    lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

/** Comparte texto plano por el Share Sheet; no usa archivos ni `file://`. */
fun shareText(
    context: Context,
    text: String,
    subject: String? = null,
    chooserTitle: String? = null,
): Boolean = runCatching {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        subject?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
    }
    val chooser = Intent.createChooser(send, chooserTitle)
    if (context !is Activity) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
    true
}.getOrDefault(false)

/**
 * Estado de conectividad reactivo para el banner preventivo de Cobros.
 * why: el cobro es online-only y el servidor asigna la numeracion fiscal; avisar antes de
 * cargar todo el formulario evita un fallo seguro — #142
 */
@Composable
fun rememberIsOnline(): Boolean {
    val context = LocalContext.current
    val connectivity = remember(context) {
        context.getSystemService(ConnectivityManager::class.java)
    }
    var online by remember(connectivity) {
        mutableStateOf(connectivity.hasInternet())
    }
    DisposableEffect(connectivity) {
        if (connectivity == null) return@DisposableEffect onDispose {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = true
            }

            override fun onLost(network: Network) {
                online = connectivity.hasInternet()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
    }
    return online
}

private fun ConnectivityManager?.hasInternet(): Boolean {
    val network = this?.activeNetwork ?: return false
    val capabilities = getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
