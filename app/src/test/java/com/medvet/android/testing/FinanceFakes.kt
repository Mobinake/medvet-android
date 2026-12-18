package com.medvet.android.testing

import com.medvet.android.data.remote.ExportApi
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

/**
 * Fake de `ExportApi` para los CSV de finanzas.
 *
 * why: la pantalla descarga los reportes por `ExportApi` y los comparte por FileProvider; el fake
 * registra reporte y año pedidos y permite simular un error HTTP sin tocar la red — #145
 */
class FakeFinanceExportApi(
    var response: Response<ResponseBody>? = null,
) : ExportApi {
    val financeCalls = mutableListOf<Pair<String, Int>>()

    override suspend fun clientsCsv(): Response<ResponseBody> = error("no usado")

    override suspend fun productsCsv(): Response<ResponseBody> = error("no usado")

    override suspend fun financeCsv(report: String, year: Int): Response<ResponseBody> {
        financeCalls += report to year
        return response ?: Response.success(
            "\uFEFFmes,facturado\n1,100.00\n".toByteArray().toResponseBody("text/csv".toMediaType()),
            Headers.headersOf(
                "Content-Disposition",
                "attachment; filename=\"finance-$report-$year.csv\"",
            ),
        )
    }
}
