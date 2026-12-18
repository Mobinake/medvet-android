package com.medvet.android.core.exports

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.ExportApi
import com.medvet.android.data.repository.CsvExportRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

/**
 * Nombre/parseo del CSV descargado y escritura en `filesDir/exports`.
 * why: el nombre viene del `Content-Disposition` y no puede escapar del directorio — #17
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CsvExportTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("exports").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `usa el filename del content-disposition`() {
        assertEquals(
            "clientes-2026.csv",
            csvExportFileName("attachment; filename=\"clientes-2026.csv\"", "clientes.csv"),
        )
    }

    @Test
    fun `soporta filename extendido en UTF-8`() {
        assertEquals(
            "clientes_dic.csv",
            csvExportFileName("attachment; filename*=UTF-8''clientes%20dic.csv", "clientes.csv"),
        )
    }

    @Test
    fun `sin header usa el nombre por defecto y agrega la extension`() {
        assertEquals("clientes.csv", csvExportFileName(null, "clientes.csv"))
        assertEquals("productos.csv", csvExportFileName("", "productos"))
    }

    @Test
    fun `el filename entre comillas no arrastra parametros extra`() {
        assertEquals(
            "clientes-2026.csv",
            csvExportFileName(
                "attachment; filename=\"clientes-2026.csv\"; size=4096; creation-date=\"Mon, 01 Dec 2026\"",
                "clientes.csv",
            ),
        )
    }

    @Test
    fun `el filename sin comillas corta en el punto y coma`() {
        assertEquals(
            "clientes.csv",
            csvExportFileName("attachment; filename=clientes.csv; size=12", "productos.csv"),
        )
    }

    @Test
    fun `un punto y coma entre comillas queda dentro del nombre`() {
        assertEquals(
            "clientes_2026.csv",
            csvExportFileName("attachment; filename=\"clientes;2026.csv\"; size=10", "clientes.csv"),
        )
    }

    @Test
    fun `el filename extendido tambien corta los parametros extra`() {
        assertEquals(
            "clientes_dic.csv",
            csvExportFileName("attachment; filename*=UTF-8''clientes%20dic.csv; size=10", "clientes.csv"),
        )
    }

    @Test
    fun `parametros previos al filename no cambian el nombre`() {
        assertEquals(
            "clientes.csv",
            csvExportFileName(
                "attachment; creation-date=\"Mon, 01 Dec 2026 10:00:00 GMT\"; filename=\"clientes.csv\"",
                "productos.csv",
            ),
        )
    }

    @Test
    fun `no permite escapar del directorio de exports`() {
        val name = csvExportFileName("attachment; filename=\"../../etc/passwd.csv\"", "clientes.csv")

        assertEquals("passwd.csv", name)
        assertFalse(name.contains("/"))
        assertFalse(name.contains(".."))
    }

    @Test
    fun `descarga clientes y conserva los bytes del servidor`() = runTest(dispatcher) {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val payload = bom + "nombre,cedula\nAna,123\n".toByteArray()
        val api = FakeExportApi(
            clients = Response.success(
                payload.toResponseBody("text/csv".toMediaType()),
                Headers.headersOf("Content-Disposition", "attachment; filename=\"clientes.csv\""),
            ),
        )

        val result = CsvExportRepository(api, root, dispatcher).exportClients()

        val file = result.getOrThrow()
        assertEquals(root, file.parentFile)
        assertEquals("clientes.csv", file.name)
        assertTrue(file.readBytes().contentEquals(payload))
    }

    @Test
    fun `el stock usa el endpoint de productos y su nombre por defecto`() = runTest(dispatcher) {
        val api = FakeExportApi(
            products = Response.success(
                "id,producto\n1,Antibiótico\n".toByteArray().toResponseBody("text/csv".toMediaType()),
            ),
        )

        val file = CsvExportRepository(api, root, dispatcher).exportProducts().getOrThrow()

        assertEquals("productos.csv", file.name)
        assertEquals(1, api.productCalls)
        assertEquals(0, api.clientCalls)
    }

    @Test
    fun `un 403 se informa como permiso insuficiente y no deja archivos`() = runTest(dispatcher) {
        val api = FakeExportApi(
            clients = Response.error(403, "".toResponseBody("application/json".toMediaType())),
        )

        val result = CsvExportRepository(api, root, dispatcher).exportClients()

        assertTrue(result.exceptionOrNull() is ApiFailure.Forbidden)
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `una descarga exitosa reemplaza la exportacion anterior`() = runTest(dispatcher) {
        val previous = File(root, "clientes.csv")
        previous.writeText("exportacion anterior")
        val api = FakeExportApi(
            clients = Response.success(
                "nombre\nnueva\n".toByteArray().toResponseBody("text/csv".toMediaType()),
            ),
        )

        val file = CsvExportRepository(api, root, dispatcher).exportClients().getOrThrow()

        assertEquals("nombre\nnueva\n", file.readText())
        assertEquals(listOf("clientes.csv"), root.list().orEmpty().toList())
    }

    @Test
    fun `si la descarga falla preserva la exportacion anterior`() = runTest(dispatcher) {
        val previous = File(root, "clientes.csv")
        previous.writeText("exportacion anterior")
        // why: se supera el tope a mitad de la escritura; el destino anterior no debe truncarse
        // ni borrarse — #17
        val oversized = ByteArray(MAX_EXPORT_BYTES.toInt() + 1)
        val api = FakeExportApi(
            clients = Response.success(oversized.toResponseBody("text/csv".toMediaType())),
        )

        val result = CsvExportRepository(api, root, dispatcher).exportClients()

        assertTrue(result.isFailure)
        assertEquals("exportacion anterior", previous.readText())
        assertEquals(
            "no debe quedar el temporal",
            listOf("clientes.csv"),
            root.list().orEmpty().toList(),
        )
    }

    @Test
    fun `el csv de finanzas usa el reporte y el año del contrato`() = runTest(dispatcher) {
        val api = FakeExportApi(
            finance = Response.success(
                "mes,facturado\n1,100.00\n".toByteArray().toResponseBody("text/csv".toMediaType()),
                Headers.headersOf("Content-Disposition", "attachment; filename=\"finance-income-2025.csv\""),
            ),
        )

        val file = CsvExportRepository(api, root, dispatcher)
            .exportFinance("income", 2025)
            .getOrThrow()

        assertEquals("finance-income-2025.csv", file.name)
        assertEquals(listOf("income" to 2025), api.financeCalls)
        assertTrue(file.readText().contains("mes,facturado"))
    }

    private class FakeExportApi(
        var clients: Response<ResponseBody> = Response.success(
            "".toByteArray().toResponseBody("text/csv".toMediaType()),
        ),
        var products: Response<ResponseBody> = Response.success(
            "".toByteArray().toResponseBody("text/csv".toMediaType()),
        ),
        var finance: Response<ResponseBody> = Response.success(
            "".toByteArray().toResponseBody("text/csv".toMediaType()),
        ),
    ) : ExportApi {
        var clientCalls = 0
        var productCalls = 0
        val financeCalls = mutableListOf<Pair<String, Int>>()

        override suspend fun clientsCsv(): Response<ResponseBody> {
            clientCalls += 1
            return clients
        }

        override suspend fun productsCsv(): Response<ResponseBody> {
            productCalls += 1
            return products
        }

        override suspend fun financeCsv(report: String, year: Int): Response<ResponseBody> {
            financeCalls += report to year
            return finance
        }
    }
}
