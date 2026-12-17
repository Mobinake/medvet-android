package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.remote.dto.InventoryCategoryDto
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.testing.FakeInventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.productDto
import com.medvet.android.testing.productEntity
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StockCatalogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeInventoryApi()
    private val dao = FakeInventoryDao()
    private lateinit var repository: InventoryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = InventoryRepository(api, dao, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `carga el catalogo desde room tras refrescar la api`() = runTest {
        api.categories = listOf(InventoryCategoryDto(1, "Antibióticos"))
        api.products = listOf(
            productDto(id = 1, name = "Amoxicilina 500 mg"),
            productDto(id = 2, name = "Ivermectina", stockQuantity = "1.00", minStock = "5.00"),
        )

        val viewModel = StockCatalogViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        assertEquals(2, viewModel.state.value.products.size)
        assertEquals(listOf("Antibióticos"), viewModel.state.value.categories.map { it.name })
        assertFalse(viewModel.state.value.loading)
        assertEquals(1, api.categoryCalls)
    }

    @Test
    fun `la busqueda filtra por nombre y por categoria`() = runTest {
        api.products = listOf(
            productDto(id = 1, name = "Amoxicilina 500 mg", categoryName = "Antibióticos"),
            productDto(id = 2, name = "Ivermectina", categoryName = "Antiparasitarios"),
        )
        val viewModel = StockCatalogViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        viewModel.onQueryChange("ivermec")
        advanceUntilIdle()
        assertEquals(listOf(2), viewModel.state.value.products.map { it.id })

        viewModel.onQueryChange("antiparas")
        advanceUntilIdle()
        assertEquals(listOf(2), viewModel.state.value.products.map { it.id })

        viewModel.onQueryChange("")
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.products.size)
    }

    @Test
    fun `el contador de stock bajo sale de room y no de la respuesta de alertas`() = runTest {
        api.products = listOf(
            productDto(id = 1, name = "Amoxicilina", stockQuantity = "1.00", minStock = "3.00"),
            productDto(id = 2, name = "Ivermectina", stockQuantity = "9.00", minStock = "3.00"),
        )
        val viewModel = StockCatalogViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.lowStockCount)
        assertTrue(viewModel.state.value.products.first { it.id == 1 }.isLowStock())
        assertFalse(viewModel.state.value.products.first { it.id == 2 }.isLowStock())
    }

    @Test
    fun `sin red muestra el ultimo cache con aviso y sin borrar filas`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 7, name = "Cacheado")))
        api.error = IOException("offline")

        val viewModel = StockCatalogViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        assertEquals(listOf(7), viewModel.state.value.products.map { it.id })
        assertEquals(R.string.stock_offline_warning, viewModel.state.value.errorRes)
        assertEquals(0, dao.markAllInactiveCalls)
    }

    @Test
    fun `la categoria elegida sobrevive al recrear el viewmodel`() = runTest {
        val saved = SavedStateHandle(mapOf("stock_query" to "amox", "stock_category" to 2))
        val viewModel = StockCatalogViewModel(repository, saved)
        advanceUntilIdle()

        assertEquals("amox", viewModel.state.value.query)
        assertEquals(2, viewModel.state.value.categoryId)
        // why: el refresco trae todo el catalogo activo y el filtro de categoria se aplica en Room — #16
        assertEquals(listOf<Int?>(null), api.productCategories.distinct())
    }

    @Test
    fun `el escaner busca por codigo de barras`() = runTest {
        api.products = listOf(
            productDto(id = 1, name = "Amoxicilina", barcode = "7791234567890"),
            productDto(id = 2, name = "Ivermectina", barcode = "7790000000001"),
        )
        val viewModel = StockCatalogViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        viewModel.onQueryChange("7791234567890")
        advanceUntilIdle()

        assertEquals(listOf(1), viewModel.state.value.products.map { it.id })
    }
}
