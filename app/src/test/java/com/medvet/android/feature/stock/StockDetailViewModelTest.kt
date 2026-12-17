package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.remote.dto.ProductDetailDto
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.testing.FakeInventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.batchDto
import com.medvet.android.testing.movementDto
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
class StockDetailViewModelTest {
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

    private fun savedState(productId: Int = 1) = SavedStateHandle(mapOf("productId" to productId))

    @Test
    fun `muestra lotes activos y los ultimos movimientos del detalle`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, stockQuantity = "5.00")))
        api.detail = ProductDetailDto(
            product = productDto(id = 1, stockQuantity = "5.00"),
            batches = listOf(batchDto(id = 5, lotNumber = "L-1", quantity = "5.00")),
            movements = listOf(movementDto(id = 9, quantity = "5.00")),
        )

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("Amoxicilina 500 mg", state.product?.name)
        assertEquals(listOf("L-1"), state.batches.map { it.lotNumber })
        assertEquals(listOf(9), state.movements.map { it.id })
        assertFalse(state.loading)
        assertEquals(1, api.detailCalls)
    }

    @Test
    fun `sin red conserva el detalle cacheado y avisa que se muestran datos guardados`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1)))
        dao.upsertBatches(listOf(com.medvet.android.testing.batchEntity(id = 5, quantity = "5.00")))
        api.error = IOException("offline")

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()

        assertEquals(listOf(5), viewModel.state.value.batches.map { it.id })
        assertEquals(R.string.stock_detail_offline_cached, viewModel.state.value.errorRes)
    }

    @Test
    fun `sin red y sin cache avisa que no hay datos guardados`() = runTest {
        api.error = IOException("offline")

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()

        assertEquals(null, viewModel.state.value.product)
        assertEquals(R.string.stock_detail_offline_empty, viewModel.state.value.errorRes)
    }

    @Test
    fun `dar de baja usa active false y marca el estado`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1)))
        api.updatedProduct = productDto(id = 1, active = false)

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()
        viewModel.deactivate()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.deactivated)
        assertEquals(false, dao.products.getValue(1).active)
        val request = api.deactivateRequests.single()
        assertEquals(1, request.first)
        assertEquals(false, request.second.active)
        assertTrue("la baja logica no debe pasar por el PATCH de edicion", api.patchRequests.isEmpty())
    }

    @Test
    fun `el badge de bajo minimo tambien se ve en el detalle`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, stockQuantity = "0.50", minStock = "3.00")))
        api.detail = ProductDetailDto(product = productDto(id = 1, stockQuantity = "0.50", minStock = "3.00"))

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()

        assertTrue(viewModel.state.value.isLowStock)
    }

    @Test
    fun `senala el primer lote FIFO aunque los lotes lleguen desordenados`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, stockQuantity = "10.00")))
        api.detail = ProductDetailDto(
            product = productDto(id = 1, stockQuantity = "10.00"),
            batches = listOf(
                batchDto(
                    id = 5,
                    productId = 1,
                    lotNumber = "L-TARDE",
                    expiryDate = "2027-06-01",
                    quantity = "5.00",
                ),
                batchDto(
                    id = 6,
                    productId = 1,
                    lotNumber = "L-PRONTO",
                    expiryDate = "2027-01-15",
                    quantity = "5.00",
                ),
            ),
        )

        val viewModel = StockDetailViewModel(repository, savedState())
        advanceUntilIdle()

        assertEquals(6, viewModel.state.value.fifoBatchId)
    }
}
