package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.testing.FakeInventoryDao
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Repositorio de stock contra un servidor HTTP real de prueba: verifica rutas, cuerpos y que las
 * escrituras sean online-only (sin red fallan visible y no tocan Room) — #16
 */
class InventoryRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var api: InventoryApi
    private val dao = FakeInventoryDao()
    private lateinit var repository: InventoryRepository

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
            .create(InventoryApi::class.java)
        repository = InventoryRepository(api, dao, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        runCatching { server.close() }
    }

    @Test
    fun `refrescar el catalogo guarda productos y pide solo activos`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = "[$PRODUCT_JSON]"))

        val result = repository.refreshProducts()

        assertEquals(1, result.getOrThrow())
        assertEquals("Amoxicilina 500 mg", dao.products.getValue(1).name)
        assertEquals("10.00", dao.products.getValue(1).stockQuantity)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertTrue(request.target, request.target.startsWith("/api/v1/inventory/products?"))
        assertTrue(request.target, request.target.contains("active=true"))
    }

    @Test
    fun `un producto dado de baja en el servidor desaparece del catalogo cacheado`() = runBlocking {
        dao.upsertProducts(
            listOf(
                com.medvet.android.testing.productEntity(id = 2, name = "Viejo"),
                com.medvet.android.testing.productEntity(id = 1, name = "Amoxicilina 500 mg"),
            ),
        )
        server.enqueue(MockResponse(code = 200, body = "[$PRODUCT_JSON]"))

        repository.refreshProducts().getOrThrow()

        assertTrue(dao.products.getValue(1).active)
        assertFalse("el producto que ya no viene del server debe quedar inactivo", dao.products.getValue(2).active)
        assertEquals(1, dao.markAllInactiveCalls)
    }

    @Test
    fun `el detalle cachea producto lotes y ultimos movimientos`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 200,
                body = """
                    {"product": $PRODUCT_JSON,
                     "batches": [{"id": 5, "product_id": 1, "lot_number": "L-1",
                                  "expiry_date": "2027-01-15", "quantity": "5.00",
                                  "created_at": "2026-12-01T10:00:00Z", "is_expired": false}],
                     "movements": [{"id": 9, "product_id": 1, "quantity": "5.00",
                                    "movement_type": "entry", "reference": null, "note": null,
                                    "date": "2026-12-11T10:00:00Z", "user_id": 7,
                                    "stock_after": "15.00"}]}
                """.trimIndent(),
            ),
        )

        val detail = repository.refreshProductDetail(1).getOrThrow()

        assertEquals(1, detail.batches.size)
        assertEquals("L-1", dao.batches.getValue(5).lotNumber)
        assertEquals("5.00", dao.movements.getValue(9).quantity)
        assertEquals("10.00", dao.products.getValue(1).stockQuantity)
        assertEquals("/api/v1/inventory/products/1", server.takeRequest().target)
    }

    @Test
    fun `crear producto manda idempotency key y stock inicial`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = PRODUCT_JSON))

        repository.createProduct(
            ProductDraft(
                name = "  Amoxicilina 500 mg ",
                categoryId = 1,
                unitId = 1,
                costPrice = "10000.00",
                salePrice = "15000.00",
                stockQuantity = "4.00",
                minStock = "3.00",
                barcode = " 779123 ",
                isMedication = true,
            ),
        ).getOrThrow()

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/inventory/products", post.target)
        assertTrue(post.headers["Idempotency-Key"]?.isNotBlank() == true)
        val body = post.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"stock_quantity\":\"4.00\""))
        assertTrue(body, body.contains("\"name\":\"Amoxicilina 500 mg\""))
        assertTrue(body, body.contains("\"barcode\":\"779123\""))
        assertTrue(body, body.contains("\"is_medication\":true"))
        assertEquals("Amoxicilina 500 mg", dao.products.getValue(1).name)
    }

    @Test
    fun `el PATCH de edicion no manda stock_quantity nunca`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = PRODUCT_JSON))

        repository.updateProduct(
            1,
            ProductDraft(
                name = "Amoxicilina 500 mg",
                categoryId = 1,
                unitId = 1,
                costPrice = "10000.00",
                salePrice = "16000.00",
                stockQuantity = "99.00",
                minStock = "3.00",
            ),
        ).getOrThrow()

        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/api/v1/inventory/products/1", patch.target)
        val body = patch.body?.utf8().orEmpty()
        assertFalse("el PATCH no debe declarar stock_quantity: $body", body.contains("stock_quantity"))
        assertTrue(body, body.contains("\"sale_price\":\"16000.00\""))
        // why: el server rechaza con 422 un null en los campos no nullables (`_aplicar_campos`) — #16
        assertFalse("el PATCH no debe mandar name nulo: $body", body.contains("\"name\":null"))
        assertFalse("el PATCH no debe mandar category_id nulo: $body", body.contains("\"category_id\":null"))
    }

    @Test
    fun `un fallo de room al cachear categorias es failure y no escapa como excepcion`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"id":1,"name":"Antibióticos"}]"""))
        dao.failReplaceCategories = true

        // why: `Result.map` re-lanza lo que tira el transform; la escritura de cache tiene que caer
        // dentro del mismo boundary que el fetch — #16
        val result = repository.refreshCategories()

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.categories.isEmpty())
        dao.failReplaceCategories = false
    }

    @Test
    fun `un fallo de room al cachear unidades es failure y no escapa como excepcion`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = """[{"id":1,"name":"Caja"}]"""))
        dao.failReplaceUnits = true

        val result = repository.refreshUnits()

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.units.isEmpty())
        dao.failReplaceUnits = false
    }

    @Test
    fun `un fallo de room al cachear el catalogo es failure y no escapa como excepcion`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = "[$PRODUCT_JSON]"))
        dao.failReplaceCatalog = true

        val result = repository.refreshProducts()

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.products.isEmpty())
        dao.failReplaceCatalog = false
    }

    @Test
    fun `un fallo de room al cachear el detalle es failure y no escapa como excepcion`() = runBlocking {
        server.enqueue(
            MockResponse(code = 200, body = """{"product": $PRODUCT_JSON, "batches": [], "movements": []}"""),
        )
        dao.failSaveDetail = true

        val result = repository.refreshProductDetail(1)

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Server
        assertEquals("fallo de Room simulado", failure.message)
        assertTrue(dao.products.isEmpty())
        dao.failSaveDetail = false
    }

    @Test
    fun `un 422 INVALID_STOCK_MOVEMENT por editar el stock no escribe room`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 422,
                body = """{"detail":"El stock no se modifica directamente: registrá un movimiento.","code":"INVALID_STOCK_MOVEMENT"}""",
            ),
        )

        val result = repository.updateProduct(
            1,
            ProductDraft(name = "Amoxicilina", categoryId = 1, unitId = 1, stockQuantity = "99.00"),
        )

        assertTrue(result.isFailure)
        val failure = result.exceptionOrNull() as ApiFailure.Validation
        assertEquals("INVALID_STOCK_MOVEMENT", failure.code)
        assertTrue(dao.products.isEmpty())
    }

    @Test
    fun `registrar una venta manda cantidad negativa y deja room al dia`() = runBlocking {
        dao.upsertProducts(listOf(com.medvet.android.testing.productEntity(id = 1, stockQuantity = "10.00")))
        server.enqueue(
            MockResponse(
                code = 201,
                body = """
                    {"id": 21, "product_id": 1, "quantity": "-4.00", "movement_type": "sale",
                     "reference": "Receta 12", "note": null, "date": "2026-12-11T10:00:00Z",
                     "user_id": 7, "stock_after": "6.00"}
                """.trimIndent(),
            ),
        )
        server.enqueue(MockResponse(code = 200, body = """{"product": ${PRODUCT_JSON.replace("\"stock_quantity\": \"10.00\"", "\"stock_quantity\": \"6.00\"")}, "batches": [], "movements": []}"""))

        val movement = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.SALE,
                quantity = MovementRules.signedQuantity(MovementType.SALE, BigDecimal("4")),
                reference = "Receta 12",
                idempotencyKey = "clave-fija",
            ),
        ).getOrThrow()

        assertEquals("-4.00", movement.quantity)
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/inventory/movements", post.target)
        assertEquals("clave-fija", post.headers["Idempotency-Key"])
        val body = post.body?.utf8().orEmpty()
        assertTrue(body, body.contains("\"quantity\":\"-4.00\""))
        assertTrue(body, body.contains("\"movement_type\":\"sale\""))
        // why: Json serializa nulls explicitos; el contrato acepta lot_number/expiry_date null en
        // una salida, pero no debe mandarse un lote inventado — #16
        assertTrue(body, body.contains("\"lot_number\":null"))

        // why: la actualizacion reactiva usa stock_after aunque el refresco del detalle falle — #16
        assertEquals("6.00", dao.products.getValue(1).stockQuantity)
        assertEquals("-4.00", dao.movements.getValue(21).quantity)
    }

    @Test
    fun `el refresco del detalle manda sobre el stock_after del movimiento`() = runBlocking {
        dao.upsertProducts(listOf(com.medvet.android.testing.productEntity(id = 1, stockQuantity = "10.00")))
        // why: el movimiento respondio 12 pero el detalle ya trae 11 (otra venta posterior); el
        // stock_after viejo no debe pisar el valor mas nuevo — #16
        server.enqueue(
            MockResponse(
                code = 201,
                body = """
                    {"id": 22, "product_id": 1, "quantity": "-3.00", "movement_type": "sale",
                     "reference": null, "note": null, "date": "2026-12-11T10:05:00Z",
                     "user_id": 7, "stock_after": "12.00"}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse(
                code = 200,
                body = """{"product": ${PRODUCT_JSON.replace("\"stock_quantity\": \"10.00\"", "\"stock_quantity\": \"11.00\"")}, "batches": [], "movements": []}""",
            ),
        )

        val movement = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.SALE,
                quantity = MovementRules.signedQuantity(MovementType.SALE, BigDecimal("3")),
            ),
        ).getOrThrow()

        assertEquals("12.00", movement.stockAfter)
        assertEquals("11.00", dao.products.getValue(1).stockQuantity)
        assertEquals("-3.00", dao.movements.getValue(22).quantity)
    }

    @Test
    fun `un fallo de room al guardar el movimiento no lo convierte en error`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 201,
                body = """
                    {"id": 30, "product_id": 1, "quantity": "-2.00", "movement_type": "sale",
                     "reference": null, "note": null, "date": "2026-12-11T10:05:00Z",
                     "user_id": 7, "stock_after": "8.00"}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse(
                code = 200,
                body = """{"product": ${PRODUCT_JSON.replace("\"stock_quantity\": \"10.00\"", "\"stock_quantity\": \"8.00\"")}, "batches": [], "movements": []}""",
            ),
        )
        dao.failInsertMovement = true

        val result = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.SALE,
                quantity = MovementRules.signedQuantity(MovementType.SALE, BigDecimal("2")),
            ),
        )

        assertTrue(result.isSuccess)
        assertEquals("8.00", dao.products.getValue(1).stockQuantity)
        dao.failInsertMovement = false
    }

    @Test
    fun `si el detalle falla se usa el stock_after del movimiento`() = runBlocking {
        dao.upsertProducts(listOf(com.medvet.android.testing.productEntity(id = 1, stockQuantity = "10.00")))
        server.enqueue(
            MockResponse(
                code = 201,
                body = """
                    {"id": 23, "product_id": 1, "quantity": "5.00", "movement_type": "entry",
                     "reference": null, "note": null, "date": "2026-12-11T10:10:00Z",
                     "user_id": 7, "stock_after": "15.00"}
                """.trimIndent(),
            ),
        )
        server.enqueue(MockResponse(code = 500, body = """{"detail":"boom"}"""))

        val movement = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.ENTRY,
                quantity = BigDecimal("5.00"),
                lotNumber = "L-1",
            ),
        ).getOrThrow()

        assertEquals("15.00", movement.stockAfter)
        // why: sin detalle fresco, el snapshot del movimiento es el unico dato de stock — #16
        assertEquals("15.00", dao.products.getValue(1).stockQuantity)
        assertEquals("5.00", dao.movements.getValue(23).quantity)
    }

    @Test
    fun `sin red el movimiento falla visible y no encola ni escribe room`() = runBlocking {
        server.close()

        val result = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.ENTRY,
                quantity = BigDecimal("2.00"),
            ),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.Network)
        assertTrue(dao.movements.isEmpty())
        assertTrue(dao.products.isEmpty())
    }

    @Test
    fun `las alertas cachean el stock bajo y los lotes por vencer`() = runBlocking {
        dao.upsertProducts(listOf(com.medvet.android.testing.productEntity(id = 1, stockQuantity = "10.00")))
        server.enqueue(
            MockResponse(
                code = 200,
                body = """
                    {"low_stock": [{"product_id": 1, "name": "Amoxicilina 500 mg",
                                    "unit_name": "Caja", "stock_quantity": "1.00",
                                    "min_stock": "3.00"}],
                     "expiring_batches": [{"batch_id": 5, "product_id": 1,
                                           "product_name": "Amoxicilina 500 mg",
                                           "lot_number": "L-1", "expiry_date": "2026-12-20",
                                           "quantity": "2.00", "days_remaining": 9,
                                           "expired_days": 0}]}
                """.trimIndent(),
            ),
        )

        val alerts = repository.refreshAlerts().getOrThrow()

        assertEquals(1, alerts.lowStock.size)
        assertEquals(1, alerts.allExpiring().size)
        assertEquals("1.00", dao.products.getValue(1).stockQuantity)
        assertEquals("2026-12-20", dao.batches.getValue(5).expiryDate)
        assertEquals("/api/v1/inventory/alerts", server.takeRequest().target)
    }

    @Test
    fun `el alias expiring del contrato se acepta ademas de expiring_batches`() {
        val decoded = json.decodeFromString(
            com.medvet.android.data.remote.dto.InventoryAlertsDto.serializer(),
            """
                {"low_stock": [],
                 "expiring": [{"batch_id": 7, "product_id": 1, "product_name": "X",
                               "lot_number": "L-2", "expiry_date": "2026-12-31",
                               "quantity": "1.00", "days_remaining": 20, "expired_days": 0}]}
            """.trimIndent(),
        )

        assertEquals(listOf(7), decoded.allExpiring().map { it.batchId })
    }

    @Test
    fun `el export devuelve el CSV que manda el servidor`() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/csv; charset=utf-8")
                .body("\uFEFFNombre,Categoría\nAmoxicilina,Antibióticos\n")
                .build(),
        )

        val csv = repository.exportProductsCsv().getOrThrow()

        // why: el BOM lo agrega el servidor; la app solo devuelve el texto sin reescribirlo — #16
        assertTrue("csv='$csv'", csv.contains("Nombre,Categoría"))
        assertTrue(csv.contains("Amoxicilina"))
        val request = server.takeRequest()
        assertTrue(request.target, request.target.startsWith("/api/v1/inventory/products/export"))
    }

    @Test
    fun `un 409 INSUFFICIENT_STOCK conserva el detalle con el disponible`() = runBlocking {
        server.enqueue(
            MockResponse(
                code = 409,
                body = """{"detail":"Stock insuficiente. Disponible: 2.00, requerido: 5.00.","code":"INSUFFICIENT_STOCK"}""",
            ),
        )

        val result = repository.registerMovement(
            MovementDraft(
                productId = 1,
                type = MovementType.SALE,
                quantity = BigDecimal("-5.00"),
            ),
        )

        val failure = result.exceptionOrNull() as ApiFailure.Conflict
        assertEquals("INSUFFICIENT_STOCK", failure.code)
        assertTrue(failure.detail.orEmpty(), failure.detail.orEmpty().contains("Disponible: 2.00"))
        assertNull(dao.movements[1])
    }

    private companion object {
        val PRODUCT_JSON = """
            {"id": 1, "name": "Amoxicilina 500 mg", "category_id": 1,
             "category_name": "Antibióticos", "unit_id": 1, "unit_name": "Caja",
             "description": null, "cost_price": "10000.00", "sale_price": "15000.00",
             "stock_quantity": "10.00", "min_stock": "3.00", "barcode": null,
             "is_medication": true, "active": true,
             "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-10T10:00:00Z"}
        """.trimIndent()
    }
}
