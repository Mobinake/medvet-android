package com.medvet.android.data.remote

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Streaming

/**
 * Descargas CSV del servidor (clientes y stock).
 *
 * why: `MedVetApi` agrupa los endpoints JSON; los exports son streaming binario y se mantienen
 * aparte para no arrastrar `ResponseBody` en el fake de la API — #17
 */
interface ExportApi {
    /** `GET /api/v1/clients/export.csv` — CSV UTF-8 con BOM. */
    @Streaming
    @GET("api/v1/clients/export.csv")
    suspend fun clientsCsv(): Response<ResponseBody>

    /** `GET /api/v1/inventory/products/export` — CSV UTF-8 con BOM, mismos filtros que el listado. */
    @Streaming
    @GET("api/v1/inventory/products/export")
    suspend fun productsCsv(): Response<ResponseBody>
}
