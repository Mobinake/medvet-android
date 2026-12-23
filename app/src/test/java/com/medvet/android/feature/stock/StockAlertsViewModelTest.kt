package com.medvet.android.feature.stock

import com.medvet.android.R
import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.remote.dto.ExpiringBatchDto
import com.medvet.android.data.remote.dto.InventoryAlertsDto
import com.medvet.android.data.remote.dto.LowStockDto
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.testing.FakeInventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.batchEntity
import com.medvet.android.testing.productEntity
import java.io.IOException
import java.time.LocalDate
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
class StockAlertsViewModelTest {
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
    fun `muestra bajo minimo y lotes que vencen en menos de 30 dias`() = runTest {
        val soon = LocalDate.now().plusDays(10).toString()
        dao.upsertProducts(
            listOf(
                productEntity(id = 1, stockQuantity = "1.00", minStock = "3.00"),
                productEntity(id = 2, stockQuantity = "9.00", minStock = "3.00"),
            ),
        )
        dao.upsertBatches(listOf(batchEntity(id = 5, productId = 1, expiryDate = soon, quantity = "2.00")))
        // why: `/inventory/alerts` es el snapshot completo; el fake refleja lo que el servidor
        // devolveria para esas filas cacheadas — #76
        api.alerts = InventoryAlertsDto(
            lowStock = listOf(
                LowStockDto(
                    productId = 1,
                    name = "Amoxicilina 500 mg",
                    unitName = "Caja",
                    stockQuantity = "1.00",
                    minStock = "3.00",
                ),
            ),
            expiringBatches = listOf(
                ExpiringBatchDto(
                    batchId = 5,
                    productId = 1,
                    productName = "Amoxicilina 500 mg",
                    lotNumber = "L-1",
                    expiryDate = soon,
                    quantity = "2.00",
                    daysRemaining = 10,
                    expiredDays = 0,
                ),
            ),
        )

        val vm = StockAlertsViewModel(repository)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf(1), state.lowStock.map { it.id })
        assertEquals(listOf(5), state.expiring.map { it.batchId })
        assertEquals(10L, vm.daysLeft(state.expiring.single()))
        assertFalse(state.isEmpty)
        assertEquals(1, api.alertsCalls)
    }

    @Test
    fun `un lote que vence despues de 30 dias no es alerta`() = runTest {
        val later = LocalDate.now().plusDays(60).toString()
        dao.upsertProducts(listOf(productEntity(id = 1, stockQuantity = "9.00", minStock = "3.00")))
        dao.upsertBatches(listOf(batchEntity(id = 5, productId = 1, expiryDate = later)))

        val vm = StockAlertsViewModel(repository)
        advanceUntilIdle()

        assertTrue(vm.state.value.expiring.isEmpty())
        assertTrue(vm.state.value.isEmpty)
    }

    @Test
    fun `sin red conserva las alertas cacheadas y avisa`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, stockQuantity = "0.00", minStock = "3.00")))
        api.error = IOException("offline")

        val vm = StockAlertsViewModel(repository)
        advanceUntilIdle()

        assertEquals(listOf(1), vm.state.value.lowStock.map { it.id })
        assertEquals(R.string.stock_offline_warning, vm.state.value.errorRes)
    }

    @Test
    fun `separa lotes vencidos de los que vencen hoy o en los proximos 30 dias`() {
        val expired = ExpiringBatchRow(
            batchId = 1,
            productId = 10,
            productName = "Vacuna",
            lotNumber = "L-OLD",
            expiryDate = "2026-12-17",
            quantity = "2.00",
        )
        val today = ExpiringBatchRow(
            batchId = 2,
            productId = 10,
            productName = "Vacuna",
            lotNumber = "L-TODAY",
            expiryDate = "2026-12-22",
            quantity = "3.00",
        )
        val soon = ExpiringBatchRow(
            batchId = 3,
            productId = 11,
            productName = "Suero",
            lotNumber = "L-SOON",
            expiryDate = "2027-01-03",
            quantity = "4.00",
        )
        val days = mapOf(1 to -5L, 2 to 0L, 3 to 12L)

        val (expiredGroup, upcomingGroup) = partitionExpiringBatches(
            batches = listOf(expired, today, soon),
            daysLeft = { days.getValue(it.batchId) },
        )

        assertEquals(listOf(1), expiredGroup.map { it.batchId })
        assertEquals(listOf(2, 3), upcomingGroup.map { it.batchId })
    }
}
