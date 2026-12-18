package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Repositorio de cobros contra un servidor HTTP real de prueba: verifica contrato, cabeceras y
 * que Room solo se escriba con la respuesta del servidor (online-only, sin cola) — #14
 */
class PaymentRepositoryTest {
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
    fun `refrescar impagos guarda en room y descarta los servicios sin costo`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 200,
                body = """
                    [
                      {"service_id":10,"service_type":"consultation","date":"2026-12-10",
                       "animal_id":5,"animal_name":"Firulais","client_id":3,"client_name":"Ana Vera",
                       "service_cost":"50000.00","payment_id":null,"installment":null,
                       "paid_installments":0},
                      {"service_id":11,"service_type":"vaccine","date":"2026-12-11",
                       "animal_id":5,"animal_name":"Firulais","client_id":3,"client_name":"Ana Vera",
                       "service_cost":"0.00","payment_id":null,"installment":null,
                       "paid_installments":0}
                    ]
                """.trimIndent(),
            ),
        )

        val result = repository.refreshUnpaid("2026-12-01", "2026-12-31", null)

        assertEquals(1, result.getOrThrow())
        assertEquals(listOf(10), dao.unpaid.map { it.serviceId })
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertTrue(request.target, request.target.startsWith("/api/v1/payments/unpaid?"))
        assertTrue(request.target, request.target.contains("date_from=2026-12-01"))
        assertTrue(request.target, request.target.contains("date_to=2026-12-31"))
    }

    @Test
    fun `crear cobro manda idempotency key y cachea el detalle`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = registerJson()))
        server.enqueue(MockResponse(code = 200, body = "[]"))

        val draft = PaymentDraft(
            serviceIds = listOf(10, 11),
            installment = 3,
            discountOrIncrease = "-5000.00",
            note = "control",
            payments = listOf(PaymentInstallmentDraft(1, "2026-12-11")),
            idempotencyKey = "clave-fija",
        )

        val dto = repository.createPayment(draft).getOrThrow()

        assertEquals("001-0000001", dto.invoice?.number)
        assertEquals("95000.00", dao.payments.getValue(100).total)
        assertEquals(3, dao.payments.getValue(100).installment)
        assertEquals(listOf("31666.67", "31666.67", "31666.66"), dao.payments.getValue(100).installmentValueList())
        assertEquals(1, dao.installments.getValue(100).size)
        assertEquals(1, dao.services.getValue(100).size)

        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/v1/payments", create.target)
        assertEquals("clave-fija", create.headers["Idempotency-Key"])
        val body = create.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"service_ids\":[10,11]"))
        assertTrue(body, body.contains("\"installment\":3"))
        assertTrue(body, body.contains("\"discount_or_increase\":\"-5000.00\""))

        val refresh = server.takeRequest()
        assertEquals("GET", refresh.method)
        assertTrue(refresh.target.startsWith("/api/v1/payments/unpaid"))
    }

    @Test
    fun `cobro parcial manda monto libre, referencia y ajustes granulares`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 201,
                body = registerJson(
                    fullyPaid = false,
                    payments = """[{"id":1,"payment_method_id":2,"payment_method_name":"Tarjeta","date":"2026-12-11","amount":"40000.00","reference":"TRF-123"}]""",
                    adjustments = """[{"id":1,"description":"Promo lanzamiento","amount":"-5000.00"},{"id":2,"description":"Recargo tarjeta","amount":"2500.00"}]""",
                ),
            ),
        )
        server.enqueue(MockResponse(code = 200, body = "[]"))

        val draft = PaymentDraft(
            serviceIds = listOf(10),
            installment = 1,
            adjustments = listOf(
                PaymentAdjustmentDraft("Promo lanzamiento", "-5000.00"),
                PaymentAdjustmentDraft("Recargo tarjeta", "2500.00"),
            ),
            payments = listOf(
                PaymentInstallmentDraft(
                    paymentMethodId = 2,
                    date = "2026-12-11",
                    amount = "40000.00",
                    reference = "TRF-123",
                ),
            ),
            idempotencyKey = "clave-parcial",
        )

        val created = repository.createPayment(draft).getOrThrow()
        assertEquals("40000.00", created.paidAmount)
        assertEquals("55000.00", created.pendingAmount)

        val create = server.takeRequest()
        val body = create.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"installment\":1"))
        assertTrue(body, body.contains("\"description\":\"Promo lanzamiento\""))
        assertTrue(body, body.contains("\"amount\":\"-5000.00\""))
        assertTrue(body, body.contains("\"description\":\"Recargo tarjeta\""))
        assertTrue(body, body.contains("\"amount\":\"2500.00\""))
        assertTrue(body, body.contains("\"payment_method_id\":2"))
        assertTrue(body, body.contains("\"amount\":\"40000.00\""))
        assertTrue(body, body.contains("\"reference\":\"TRF-123\""))

        val stored = dao.payments.getValue(100)
        assertEquals("40000.00", stored.paidAmount)
        assertEquals("55000.00", stored.pendingAmount)
        val row = dao.installments.getValue(100).single()
        assertEquals("40000.00", row.amount)
        assertEquals("TRF-123", row.reference)
        assertEquals(
            listOf("Promo lanzamiento" to "-5000.00", "Recargo tarjeta" to "2500.00"),
            dao.adjustments.getValue(100).map { it.description to it.amount },
        )
        assertTrue(server.takeRequest().target.startsWith("/api/v1/payments/unpaid"))
    }

    @Test
    fun `un fallo de room al refrescar impagos no convierte el cobro en error`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = registerJson()))
        server.enqueue(MockResponse(code = 200, body = "[]"))
        dao.failClearUnpaid = true

        val result = repository.createPayment(
            PaymentDraft(
                serviceIds = listOf(10),
                payments = listOf(PaymentInstallmentDraft(1, "2026-12-11")),
                idempotencyKey = "clave-fallo-cache",
            ),
        )

        assertTrue(result.isSuccess)
        assertTrue(dao.payments.containsKey(result.getOrThrow().id))
        dao.failClearUnpaid = false
    }

    @Test
    fun `un fallo de room al cachear la cuota no convierte el PATCH en error`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = registerJson()))
        dao.failUpsertPayment = true

        val result = repository.addInstallments(
            100,
            listOf(PaymentInstallmentDraft(1, "2026-12-11")),
        )

        assertTrue(result.isSuccess)
        dao.failUpsertPayment = false
    }

    @Test
    fun `un fallo de room al cachear el cobro confirmado no lo convierte en error`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = registerJson()))
        server.enqueue(MockResponse(code = 200, body = "[]"))
        dao.failUpsertPayment = true

        // why: el cobro ya quedo registrado en el servidor; el fallo de Room solo deja la cache sin
        // actualizar y el refresco best-effort de impagos igual se intenta — #14
        val result = repository.createPayment(
            PaymentDraft(
                serviceIds = listOf(10),
                payments = listOf(PaymentInstallmentDraft(1, "2026-12-11")),
                idempotencyKey = "clave-fallo-cache-alta",
            ),
        )

        assertTrue(result.isSuccess)
        assertEquals("001-0000001", result.getOrThrow().invoice?.number)
        assertTrue(dao.payments.isEmpty())
        server.takeRequest()
        assertTrue(server.takeRequest().target.startsWith("/api/v1/payments/unpaid"))
        dao.failUpsertPayment = false
    }

    @Test
    fun `un fallo de room al cachear impagos devuelve failure y no escapa como excepcion`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"service_id":10,"service_type":"consultation",
            "date":"2026-12-10","animal_id":5,"animal_name":"Firulais","client_id":3,
            "client_name":"Ana Vera","service_cost":"50000.00","payment_id":null,
            "installment":null,"paid_installments":0}]"""))
        dao.failClearUnpaid = true

        val result = repository.refreshUnpaid()

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.unpaid.isEmpty())
        dao.failClearUnpaid = false
    }

    @Test
    fun `un fallo de room al cachear metodos de pago devuelve failure`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"id":1,"name":"Efectivo"}]"""))
        dao.failReplaceMethods = true

        val result = repository.refreshPaymentMethods()

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.methods.isEmpty())
        dao.failReplaceMethods = false
    }

    @Test
    fun `un fallo de room al cachear el detalle de un cobro devuelve failure`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = registerJson()))
        dao.failUpsertPayment = true

        val result = repository.refreshPayment(100)

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.payments.isEmpty())
        dao.failUpsertPayment = false
    }

    @Test
    fun `un 409 PAYMENT_ALREADY_SETTLED no escribe nada en room`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 409,
                body = """{"detail":"Alguno de los servicios ya fue cobrado.","code":"PAYMENT_ALREADY_SETTLED"}""",
            ),
        )

        val result = repository.createPayment(
            PaymentDraft(serviceIds = listOf(10), payments = listOf(PaymentInstallmentDraft(1, "2026-12-11"))),
        )

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Conflict
        assertEquals("PAYMENT_ALREADY_SETTLED", failure.code)
        assertTrue(dao.payments.isEmpty())
        assertTrue(dao.unpaid.isEmpty())
    }

    @Test
    fun `sin red el cobro falla visible y no encola nada`() = runBlocking {
        server.close()

        val result = repository.createPayment(
            PaymentDraft(serviceIds = listOf(10), payments = listOf(PaymentInstallmentDraft(1, "2026-12-11"))),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.Network)
        assertTrue(dao.payments.isEmpty())
        assertTrue(dao.installments.isEmpty())
    }

    @Test
    fun `refrescar metodos de pago y crear uno nuevo actualiza room`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"id":1,"name":"Efectivo"}]"""))
        repository.refreshPaymentMethods().getOrThrow()
        server.takeRequest()

        server.enqueue(MockResponse(code = 201, body = """{"id":2,"name":"Transferencia"}"""))
        val created = repository.createPaymentMethod("  Transferencia ").getOrThrow()

        assertEquals(2, created.id)
        assertEquals(setOf(1, 2), dao.methods.keys)
        assertEquals("Efectivo", dao.methods.getValue(1).name)
        assertEquals("Transferencia", dao.methods.getValue(2).name)

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/payment-methods", post.target)
        assertEquals("""{"name":"Transferencia"}""", post.body?.utf8())
    }

    @Test
    fun `registrar cuotas usa PATCH y refresca el detalle`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 200,
                body = registerJson(
                    fullyPaid = false,
                    payments = """
                        [{"id":1,"payment_method_id":1,"payment_method_name":"Efectivo","date":"2026-12-11"},
                         {"id":2,"payment_method_id":2,"payment_method_name":"Tarjeta","date":"2026-12-12"}]
                    """.trimIndent(),
                ),
            ),
        )

        val dto = repository.addInstallments(
            100,
            listOf(PaymentInstallmentDraft(2, "2026-12-12")),
        ).getOrThrow()

        assertEquals(2, dto.payments.size)
        assertEquals(2, dao.installments.getValue(100).size)
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/api/v1/payments/100", patch.target)
        // why: sin la cabecera el servidor no puede reconocer el reintento y duplica cuotas — #74
        val clave = patch.headers["Idempotency-Key"]
        assertTrue("falta Idempotency-Key: $clave", !clave.isNullOrBlank())
        assertTrue(clave.orEmpty(), UUID_PATTERN.matches(clave.orEmpty()))
        val body = patch.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"payment_method_id\":2"))
        assertTrue(body, body.contains("\"date\":\"2026-12-12\""))
    }

    @Test
    fun `un reintento de cuotas manda la misma Idempotency-Key y el mismo cuerpo`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = registerJson()))
        server.enqueue(MockResponse(code = 200, body = registerJson()))
        val clave = "cuota-reintento-fija"

        repository.addInstallments(100, listOf(PaymentInstallmentDraft(2, "2026-12-12")), clave)
            .getOrThrow()
        repository.addInstallments(100, listOf(PaymentInstallmentDraft(2, "2026-12-12")), clave)
            .getOrThrow()

        val primera = server.takeRequest()
        val reintento = server.takeRequest()
        assertEquals(clave, primera.headers["Idempotency-Key"])
        assertEquals(clave, reintento.headers["Idempotency-Key"])
        assertEquals(primera.body?.utf8(), reintento.body?.utf8())
    }

    @Test
    fun `editar la nota manda solo note`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = registerJson()))

        repository.updateNote(100, "  pagado en caja ").getOrThrow()

        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        val clave = patch.headers["Idempotency-Key"]
        assertTrue("falta Idempotency-Key: $clave", !clave.isNullOrBlank())
        assertTrue(clave.orEmpty(), UUID_PATTERN.matches(clave.orEmpty()))
        val body = patch.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"note\":\"pagado en caja\""))
        assertTrue(body, !body.contains("payment_method_id"))
    }

    @Test
    fun `refrescar un cobro guarda importes y factura`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = registerJson()))

        repository.refreshPayment(100).getOrThrow()

        val stored = dao.payments.getValue(100)
        assertEquals("95000.00", stored.total)
        assertEquals("95000.00", stored.paidAmount)
        assertEquals("0.00", stored.pendingAmount)
        assertEquals("001-0000001", stored.invoiceNumber)
        assertTrue(stored.fullyPaid)
        assertNotNull(dao.installments[100])
        assertEquals("RC-1", dao.installments.getValue(100).single().reference)
        assertEquals("Promo lanzamiento", dao.adjustments.getValue(100).single().description)
    }

    private fun registerJson(
        fullyPaid: Boolean = true,
        payments: String = """[{"id":1,"payment_method_id":1,"payment_method_name":"Efectivo","date":"2026-12-11","amount":"95000.00","reference":"RC-1"}]""",
        adjustments: String = """[{"id":1,"description":"Promo lanzamiento","amount":"-5000.00"}]""",
    ): String {
        val paid = if (fullyPaid) "95000.00" else "40000.00"
        val pending = if (fullyPaid) "0.00" else "55000.00"
        return """
        {
          "id": 100,
          "client_id": 3,
          "client_name": "Ana Vera",
          "installment": 3,
          "discount_or_increase": "-5000.00",
          "adjustments": $adjustments,
          "total": "95000.00",
          "paid_amount": "$paid",
          "pending_amount": "$pending",
          "installment_value": "31666.67",
          "installment_values": ["31666.67","31666.67","31666.66"],
          "note": "control",
          "fully_paid": $fullyPaid,
          "invoice": {"id":1,"serie_id":1,"number":"001-0000001","date":"2026-12-11",
                      "client_id":3,"client_name":"Ana Vera","total_amount":"95000.00",
                      "tax_amount":"0.00","exempt_amount":"95000.00","payment_method":"Efectivo",
                      "notes":"","lines":[]},
          "invoice_pending_timbrado": false,
          "payments": $payments,
          "services": [{"id":10,"service_type":"consultation","date":"2026-12-10",
                        "animal_id":5,"animal_name":"Firulais","service_cost":"100000.00"}],
          "created_at": "2026-12-11T10:00:00Z"
        }
    """.trimIndent()
    }

    private companion object {
        /** Forma de la clave por defecto: `UUID.randomUUID()` del repositorio. */
        val UUID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
