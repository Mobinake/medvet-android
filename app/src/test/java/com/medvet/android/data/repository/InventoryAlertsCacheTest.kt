package com.medvet.android.data.repository

import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.batchEntity
import com.medvet.android.testing.productEntity
import java.time.LocalDate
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
 * Snapshot de alertas de stock: el producto padre tiene que existir en Room antes de escribir sus
 * lotes (FK de `inventory_batches`) y el snapshot tiene que borrar lo que el servidor ya no reporta
 * — #76
 */
class InventoryAlertsCacheTest {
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
    fun `un lote de un producto no cacheado cachea el producto antes de escribir el lote`() =
        runBlocking {
            server.enqueue(
                MockResponse(code = 200, body = alertsJson(expiring = expiringBatchJson(5, 77, inDays(5)))),
            )
            server.enqueue(MockResponse(code = 200, body = detailJson(77)))

            val alerts = repository.refreshAlerts().getOrThrow()

            assertEquals(1, alerts.allExpiring().size)
            // why: sin la fila padre el upsert del lote viola la FK y la pantalla queda vacia — #76
            assertTrue("el producto del lote debe quedar cacheado", dao.products.containsKey(77))
            assertEquals(77, dao.batches.getValue(5).productId)
            assertEquals("/api/v1/inventory/alerts", server.takeRequest().target)
            assertEquals("/api/v1/inventory/products/77", server.takeRequest().target)
        }

    @Test
    fun `si el detalle del producto falla no se escribe un lote huerfano`() = runBlocking {
        server.enqueue(
            MockResponse(code = 200, body = alertsJson(expiring = expiringBatchJson(5, 77, inDays(5)))),
        )
        server.enqueue(MockResponse(code = 500, body = """{"detail":"boom"}"""))

        val alerts = repository.refreshAlerts().getOrThrow()

        // why: el resto de las alertas no se pierde por un detalle que fallo, pero el lote sin fila
        // padre no se escribe — #76
        assertEquals(1, alerts.allExpiring().size)
        assertTrue(dao.batches.isEmpty())
        assertFalse(dao.products.containsKey(77))
    }

    @Test
    fun `con el producto y el lote cacheados no se pide el detalle`() = runBlocking {
        val expiry = inDays(5)
        dao.upsertProducts(listOf(productEntity(id = 1)))
        dao.upsertBatches(listOf(batchEntity(id = 5, productId = 1, expiryDate = expiry)))
        server.enqueue(MockResponse(code = 200, body = alertsJson(expiring = expiringBatchJson(5, 1, expiry))))

        repository.refreshAlerts().getOrThrow()

        assertEquals(1, server.requestCount)
        assertEquals("2.00", dao.batches.getValue(5).quantity)
    }

    @Test
    fun `un lote agotado que el servidor ya no reporta se borra del cache`() = runBlocking {
        dao.upsertProducts(listOf(productEntity(id = 1)))
        dao.upsertBatches(listOf(batchEntity(id = 9, productId = 1, expiryDate = inDays(5))))
        server.enqueue(MockResponse(code = 200, body = alertsJson()))

        repository.refreshAlerts().getOrThrow()

        // why: el lote agotado ya no viene en `/alerts` y su fila vieja seguiria en "Vencen en menos
        // de 30 dias" — #76
        assertNull(dao.batches[9])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `un lote no vencido fuera de la ventana de 30 dias no se toca`() = runBlocking {
        val farExpiry = LocalDate.now().plusDays(200).toString()
        dao.upsertProducts(listOf(productEntity(id = 1)))
        dao.upsertBatches(listOf(batchEntity(id = 11, productId = 1, expiryDate = farExpiry)))
        server.enqueue(MockResponse(code = 200, body = alertsJson()))

        repository.refreshAlerts().getOrThrow()

        assertEquals(farExpiry, dao.batches.getValue(11).expiryDate)
    }

    @Test
    fun `un producto que dejo de estar bajo minimo se refresca y sale de la alerta`() = runBlocking {
        dao.upsertProducts(
            listOf(productEntity(id = 5, name = "Ivermectina", stockQuantity = "1.00", minStock = "10.00")),
        )
        server.enqueue(MockResponse(code = 200, body = alertsJson()))
        server.enqueue(MockResponse(code = 200, body = detailJson(5, stockQuantity = "25.00")))

        repository.refreshAlerts().getOrThrow()

        // why: el bajo minimo se deriva del stock cacheado; si se repuso en otro dispositivo el
        // producto no viene en `low_stock` y la fila vieja seguiria marcada — #76
        assertEquals("25.00", dao.products.getValue(5).stockQuantity)
        assertTrue(dao.lowStockProductIds().isEmpty())
        assertEquals("/api/v1/inventory/alerts", server.takeRequest().target)
        assertEquals("/api/v1/inventory/products/5", server.takeRequest().target)
    }

    @Test
    fun `un producto bajo minimo sin catalogo local queda cacheado y visible`() = runBlocking {
        // why: el producto no esta en el catalogo local ni tiene lote por vencer; antes se filtraba
        // por los ids de `expiring` y `updateStockSnapshot` no insertaba la fila, asi que la alerta
        // se perdia en pantalla — #94
        server.enqueue(
            MockResponse(code = 200, body = alertsJson(lowStock = lowStockJson(88, stock = "9.00"))),
        )
        server.enqueue(MockResponse(code = 200, body = detailJson(88, stockQuantity = "1.00")))

        repository.refreshAlerts().getOrThrow()

        assertTrue("el producto bajo minimo debe quedar cacheado", dao.products.containsKey(88))
        // why: el detalle cacheado trae el stock fresco; si el snapshot de alertas lo pisara, el
        // producto (9.00 >= 3.00 en el snapshot) dejaria de figurar bajo minimo — #94
        assertEquals("1.00", dao.products.getValue(88).stockQuantity)
        assertEquals(listOf(88), dao.lowStockProductIds())
        assertEquals("/api/v1/inventory/alerts", server.takeRequest().target)
        assertEquals("/api/v1/inventory/products/88", server.takeRequest().target)
    }

    private fun inDays(days: Long): String = LocalDate.now().plusDays(days).toString()

    private fun alertsJson(expiring: String = "", lowStock: String = ""): String =
        """{"low_stock":[$lowStock], "expiring_batches":[$expiring]}"""

    private fun lowStockJson(productId: Int, stock: String): String =
        """
            {"product_id": $productId, "name": "Producto $productId", "unit_name": "Caja",
             "stock_quantity": "$stock", "min_stock": "3.00"}
        """.trimIndent()

    private fun expiringBatchJson(batchId: Int, productId: Int, expiry: String): String =
        """
            {"batch_id": $batchId, "product_id": $productId, "product_name": "Producto $productId",
             "lot_number": "L-1", "expiry_date": "$expiry", "quantity": "2.00",
             "days_remaining": 5, "expired_days": 0}
        """.trimIndent()

    private fun detailJson(productId: Int, stockQuantity: String = "7.00"): String =
        """
            {"product": {"id": $productId, "name": "Producto $productId", "category_id": 1,
                         "category_name": "Antibióticos", "unit_id": 1, "unit_name": "Caja",
                         "description": null, "cost_price": "1000.00", "sale_price": "1500.00",
                         "stock_quantity": "$stockQuantity", "min_stock": "3.00", "barcode": null,
                         "is_medication": false, "active": true,
                         "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-10T10:00:00Z"},
             "batches": [], "movements": []}
        """.trimIndent()
}
