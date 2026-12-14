package com.medvet.android.data.repository

import com.medvet.android.core.network.ApiFailure
import com.medvet.android.data.remote.InventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.productEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Catalogo paginado: `replaceActiveCatalog` da de baja todo lo que no venga en la respuesta, asi que
 * el refresco tiene que recorrer todas las paginas antes de reemplazar — #76
 */
class InventoryPagingTest {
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
    fun `el catalogo recorre todas las paginas antes de reemplazar`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = productsPage(1..200)))
        server.enqueue(MockResponse(code = 200, body = productsPage(201..201)))

        val total = repository.refreshProducts().getOrThrow()

        assertEquals(201, total)
        assertEquals(201, dao.products.size)
        // why: el producto de la segunda pagina quedaba inactivo con el pedido de una sola pagina — #76
        assertTrue("el producto de la ultima pagina debe quedar activo", dao.products.getValue(201).active)
        assertTrue(dao.products.values.all { it.active })
        assertEquals(1, dao.markAllInactiveCalls)

        val first = server.takeRequest().target
        val second = server.takeRequest().target
        assertTrue(first, first.contains("offset=0"))
        assertTrue(second, second.contains("offset=200"))
        assertTrue(second, second.contains("limit=200"))
    }

    @Test
    fun `una pagina llena pide la siguiente y corta con la vacia`() = runBlocking {
        server.enqueue(MockResponse(code = 200, body = productsPage(1..200)))
        server.enqueue(MockResponse(code = 200, body = "[]"))

        val total = repository.refreshProducts().getOrThrow()

        assertEquals(200, total)
        assertEquals(2, server.requestCount)
        assertTrue(server.takeRequest().target.contains("offset=0"))
        assertTrue(server.takeRequest().target.contains("offset=200"))
    }

    @Test
    fun `un fallo en la segunda pagina no reemplaza el catalogo`() = runBlocking {
        dao.upsertProducts(listOf(productEntity(id = 500, name = "Viejo")))
        server.enqueue(MockResponse(code = 200, body = productsPage(1..200)))
        server.enqueue(MockResponse(code = 500, body = """{"detail":"boom"}"""))

        val result = repository.refreshProducts()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ApiFailure.Server)
        // why: reemplazar con una pagina parcial daria de baja el resto del catalogo — #76
        assertEquals(0, dao.markAllInactiveCalls)
        assertEquals(1, dao.products.size)
        assertTrue(dao.products.getValue(500).active)
        assertFalse(dao.products.containsKey(1))
    }

    private fun productsPage(ids: IntRange): String = ids.joinToString(",", "[", "]") { productJson(it) }

    private fun productJson(id: Int): String =
        """
            {"id": $id, "name": "Producto $id", "category_id": 1, "category_name": "Antibióticos",
             "unit_id": 1, "unit_name": "Caja", "description": null, "cost_price": "1000.00",
             "sale_price": "1500.00", "stock_quantity": "10.00", "min_stock": "3.00",
             "barcode": null, "is_medication": false, "active": true,
             "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-10T10:00:00Z"}
        """.trimIndent()
}
