package com.medvet.android.core.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Cliente HTTP dedicado a los logos de los documentos.
 *
 * why: `clinic_config.logo_url` puede apuntar a un CDN/bucket externo y el cliente de la API
 * reescribe scheme/host/port contra el backend ([BaseUrlInterceptor]) y adjunta el token de sesion
 * ([AuthInterceptor]); los logos necesitan su propio cliente y un timeout acotado para no demorar
 * la generacion offline del PDF — #78
 */
object LogoHttpClient {
    /** Nombre del cliente dentro del grafo de Hilt. */
    const val QUALIFIER = "logo-client"

    /** Tope por conexion, por lectura y total de la llamada; el logo es opcional y no debe bloquear. */
    const val TIMEOUT_SECONDS = 5L

    fun build(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
}
