package com.medvet.android.data.repository

import com.medvet.android.core.exports.CLIENTS_CSV_FALLBACK
import com.medvet.android.core.exports.MAX_EXPORT_BYTES
import com.medvet.android.core.exports.PRODUCTS_CSV_FALLBACK
import com.medvet.android.core.exports.csvExportFileName
import com.medvet.android.core.exports.financeCsvFallback
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.ExportApi
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response

/**
 * Descarga los CSV de clientes y stock a `filesDir/exports` por streaming.
 *
 * why: se comparten por el Share Sheet, no se abren con el visor; el archivo queda local para
 * reenviarlo sin volver a pedirlo — #17
 */
class CsvExportRepository(
    private val api: ExportApi,
    private val root: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun exportClients(): Result<File> = download(CLIENTS_CSV_FALLBACK) { api.clientsCsv() }

    suspend fun exportProducts(): Result<File> = download(PRODUCTS_CSV_FALLBACK) { api.productsCsv() }

    /** Reportes contables de finanzas anuales: `income`, `payment-methods` o `debtors` — #145. */
    suspend fun exportFinance(report: String, year: Int): Result<File> =
        download(financeCsvFallback(report, year)) { api.financeCsv(report, year) }

    private suspend fun download(
        fallbackName: String,
        call: suspend () -> Response<ResponseBody>,
    ): Result<File> = withContext(dispatcher) {
        try {
            val response = call()
            if (!response.isSuccessful) throw HttpException(response)
            val name = csvExportFileName(response.headers()["Content-Disposition"], fallbackName)
            val body = response.body() ?: error("El servidor devolvió un archivo vacío.")
            val directory = root.apply { mkdirs() }
            val target = File(directory, name)
            // why: se descarga a un temporal y recien se reemplaza el destino al terminar; si la
            // descarga falla, la exportacion anterior sigue disponible para reenviar — #17
            val temp = File.createTempFile("export-", ".tmp", directory)
            try {
                body.byteStream().use { source -> writeLimited(source, temp) }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                }
                Result.success(target)
            } catch (error: Throwable) {
                temp.delete()
                if (error is CancellationException) throw error
                throw error
            } finally {
                if (temp.exists()) temp.delete()
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error.toApiFailure())
        }
    }

    private fun writeLimited(source: InputStream, target: File) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        FileOutputStream(target).use { output ->
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_EXPORT_BYTES) {
                    throw IllegalStateException("El export supera los 25 MB permitidos.")
                }
                output.write(buffer, 0, read)
            }
            output.flush()
        }
    }
}
