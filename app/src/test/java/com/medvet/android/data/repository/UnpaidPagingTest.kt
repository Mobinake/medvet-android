package com.medvet.android.data.repository

import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.testing.FakePaymentDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Impagos paginados y respeto del filtro activo: el pedido original traia solo la primera pagina y
 * el refresco posterior a un cobro consultaba sin filtros — #76
 */
class UnpaidPagingTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MedVetApi
    private val dao = FakePaymentDao()
    private lateinit var repository: PaymentRepository

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(MedVetApi::class.java)
        repository = PaymentRepository(api, dao, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
    }

    @Test
    fun `los impagos recorren todas las paginas antes de reemplazar la cache`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = unpaidPage(1..100)))
        server.enqueue(MockResponse(code = 200, body = unpaidPage(101..101)))

        val total = repository.refreshUnpaid().getOrThrow()

        assertEquals(101, total)
        assertEquals(101, dao.unpaid.size)
        assertEquals(101, dao.unpaid.maxOf { it.serviceId })

        val first = server.takeRequest().target
        val second = server.takeRequest().target
        assertTrue(first, first.contains("offset=0"))
        assertTrue(second, second.contains("offset=100"))
        assertTrue(second, second.contains("limit=100"))
    }

    @Test
    fun `cada pagina manda el filtro de rango y cliente`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = unpaidPage(1..100)))
        server.enqueue(MockResponse(code = 200, body = unpaidPage(101..101)))

        repository.refreshUnpaid("2026-12-01", "2026-12-31", 3).getOrThrow()

        listOf(
            server.takeRequest().target,
            server.takeRequest().target,
        ).forEach { target ->
            assertTrue(target, target.contains("date_from=2026-12-01"))
            assertTrue(target, target.contains("date_to=2026-12-31"))
            assertTrue(target, target.contains("client_id=3"))
        }
    }

    @Test
    fun `tras crear un cobro el refresco reusa el filtro activo`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = "[]"))
        repository.refreshUnpaid("2026-12-01", "2026-12-31", 3).getOrThrow()
        server.takeRequest()

        server.enqueue(MockResponse(code = 201, body = REGISTER_JSON))
        server.enqueue(MockResponse(code = 200, body = "[]"))

        repository.createPayment(
            PaymentDraft(
                serviceIds = listOf(10),
                payments = listOf(PaymentInstallmentDraft(1, "2026-12-11")),
                idempotencyKey = "clave-filtro",
            ),
        ).getOrThrow()

        assertEquals("/api/v1/payments", server.takeRequest().target)
        val refresh = server.takeRequest().target
        // why: sin filtros el refresco post-cobro pisa en Room el rango/cliente que el usuario ve — #76
        assertTrue(refresh, refresh.contains("date_from=2026-12-01"))
        assertTrue(refresh, refresh.contains("date_to=2026-12-31"))
        assertTrue(refresh, refresh.contains("client_id=3"))
    }

    @Test
    fun `sin un refresco previo el post-cobro consulta sin filtros`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = REGISTER_JSON))
        server.enqueue(MockResponse(code = 200, body = "[]"))

        repository.createPayment(
            PaymentDraft(
                serviceIds = listOf(10),
                payments = listOf(PaymentInstallmentDraft(1, "2026-12-11")),
                idempotencyKey = "clave-sin-filtro",
            ),
        ).getOrThrow()

        assertEquals("/api/v1/payments", server.takeRequest().target)
        val refresh = server.takeRequest().target
        assertTrue(refresh, refresh.startsWith("/api/v1/payments/unpaid"))
        assertTrue(refresh, !refresh.contains("date_from"))
        assertTrue(refresh, !refresh.contains("client_id"))
    }

    private fun unpaidPage(ids: IntRange): String =
        ids.joinToString(",", "[", "]") { unpaidJson(it) }

    private fun unpaidJson(serviceId: Int): String =
        """
            {"service_id": $serviceId, "service_type": "consultation", "date": "2026-12-10",
             "animal_id": 5, "animal_name": "Firulais", "client_id": 3, "client_name": "Ana Vera",
             "service_cost": "50000.00", "payment_id": null, "installment": null,
             "paid_installments": 0}
        """.trimIndent()

    private companion object {
        val REGISTER_JSON = """
            {"id": 100, "client_id": 3, "client_name": "Ana Vera", "installment": 1,
             "discount_or_increase": null, "total": "50000.00", "installment_value": "50000.00",
             "installment_values": ["50000.00"], "note": "", "fully_paid": true, "invoice": null,
             "invoice_pending_timbrado": false,
             "payments": [{"id": 1, "payment_method_id": 1, "payment_method_name": "Efectivo",
                           "date": "2026-12-11"}],
             "services": [], "created_at": "2026-12-11T10:00:00Z"}
        """.trimIndent()
    }
}
