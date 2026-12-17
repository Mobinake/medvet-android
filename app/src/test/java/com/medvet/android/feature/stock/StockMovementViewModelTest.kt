package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.data.repository.MovementType
import com.medvet.android.testing.FakeInventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.batchEntity
import com.medvet.android.testing.httpError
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StockMovementViewModelTest {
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

    private fun viewModel(type: String? = null) = StockMovementViewModel(
        repository,
        SavedStateHandle(
            buildMap {
                put("productId", 1)
                if (type != null) put("movementType", type)
            },
        ),
    )

    @Test
    fun `una entrada manda la cantidad positiva y el lote`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onQuantityChange("2,5")
        vm.onLotChange("L-9")
        vm.onExpiryChange("2027-03-01")
        vm.submit()
        advanceUntilIdle()

        val body = api.movementRequests.single()
        assertEquals("2.50", body.quantity)
        assertEquals("entry", body.movementType)
        assertEquals("L-9", body.lotNumber)
        assertEquals("2027-03-01", body.expiryDate)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `una venta se registra negativa aunque se escriba en positivo`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.selectType(MovementType.SALE)
        vm.onQuantityChange("4")
        vm.submit()
        advanceUntilIdle()

        val body = api.movementRequests.single()
        assertEquals("-4.00", body.quantity)
        assertEquals("sale", body.movementType)
        assertNull("la venta no manda lote", body.lotNumber)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `una cantidad vacia no llega al servidor`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_quantity_invalid, vm.state.value.errorRes)
        assertTrue(api.movementRequests.isEmpty())
    }

    @Test
    fun `un ajuste en cero se rechaza con el mensaje del signo`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.selectType(MovementType.ADJUSTMENT)
        vm.onQuantityChange("0")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_adjustment_zero, vm.state.value.errorRes)
        assertTrue(api.movementRequests.isEmpty())
    }

    @Test
    fun `una entrada sin lote en un producto trazado se avisa antes de la red`() = runTest {
        dao.upsertBatches(listOf(batchEntity(id = 5, productId = 1, quantity = "5.00")))
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(vm.state.value.hasBatches)

        vm.onQuantityChange("1")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_lot_required_local, vm.state.value.errorRes)
        assertTrue(api.movementRequests.isEmpty())
    }

    @Test
    fun `LOT_REQUIRED del servidor se muestra con su mensaje`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        api.error = httpError(
            422,
            """{"detail":"El producto tiene trazabilidad por lote.","code":"LOT_REQUIRED"}""",
        )

        vm.onQuantityChange("1")
        vm.onLotChange("L-1")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_lot_required, vm.state.value.errorRes)
        assertFalse(vm.state.value.done)
    }

    @Test
    fun `INSUFFICIENT_STOCK muestra el detalle con el disponible`() = runTest {
        val vm = viewModel("sale")
        advanceUntilIdle()
        api.error = httpError(
            409,
            """{"detail":"Stock insuficiente. Disponible: 2.00, requerido: 9.00.","code":"INSUFFICIENT_STOCK"}""",
        )

        vm.onQuantityChange("9")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_insufficient_stock, vm.state.value.errorRes)
        assertTrue(vm.state.value.errorDetail.orEmpty().contains("Disponible: 2.00"))
        assertFalse(vm.state.value.done)
    }

    @Test
    fun `sin red el movimiento no se encola ni se da por registrado`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        api.error = IOException("offline")

        vm.onQuantityChange("1")
        vm.onLotChange("L-1")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_offline, vm.state.value.errorRes)
        assertFalse(vm.state.value.done)
        assertTrue(dao.movements.isEmpty())
    }

    @Test
    fun `al pasar a salida no se valida el vencimiento oculto`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onExpiryChange("31/12/2026")
        vm.selectType(MovementType.SALE)
        vm.onQuantityChange("2")
        vm.submit()
        advanceUntilIdle()

        assertNull(vm.state.value.errorRes)
        val body = api.movementRequests.single()
        assertEquals("sale", body.movementType)
        assertNull("la salida no manda vencimiento", body.expiryDate)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `una fecha de vencimiento mal escrita se rechaza en la app`() = runTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onQuantityChange("1")
        vm.onLotChange("L-1")
        vm.onExpiryChange("31/12/2026")
        vm.submit()
        advanceUntilIdle()

        assertEquals(R.string.stock_error_invalid_date, vm.state.value.errorRes)
        assertTrue(api.movementRequests.isEmpty())
    }

    @Test
    fun `el tipo inicial puede venir de la ruta`() = runTest {
        val vm = viewModel("loss")
        advanceUntilIdle()

        assertEquals(MovementType.LOSS, vm.state.value.type)
    }

    @Test
    fun `previsualiza el stock resultante y avisa si cae bajo el minimo`() = runTest {
        dao.upsertProducts(
            listOf(
                com.medvet.android.testing.productEntity(
                    id = 1,
                    stockQuantity = "10.00",
                    minStock = "3.00",
                ),
            ),
        )
        val vm = viewModel("entry")
        advanceUntilIdle()

        vm.onQuantityChange("2")
        assertEquals(java.math.BigDecimal("12.00"), vm.state.value.previewStock)
        assertFalse(vm.state.value.previewBelowMinimum)

        vm.selectType(MovementType.SALE)
        vm.onQuantityChange("8")
        assertEquals(java.math.BigDecimal("2.00"), vm.state.value.previewStock)
        assertTrue(vm.state.value.previewBelowMinimum)

        vm.onQuantityChange("")
        assertNull(vm.state.value.previewStock)
        assertFalse(vm.state.value.previewBelowMinimum)
    }

    @Test
    fun `restaura el borrador del movimiento al recrear el viewmodel`() = runTest {
        val handle = SavedStateHandle(
            mapOf(
                "productId" to 1,
                "movementType" to "entry",
                "draft_movement_type" to "sale",
                "draft_movement_quantity" to "2,5",
                "draft_movement_reference" to "REC-1",
                "draft_movement_note" to "nota del borrador",
                "draft_movement_lot" to "L-9",
                "draft_movement_expiry" to "2027-03-01",
            ),
        )

        val vm = StockMovementViewModel(repository, handle)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(MovementType.SALE, state.type)
        assertEquals("2,5", state.quantity)
        assertEquals("REC-1", state.reference)
        assertEquals("nota del borrador", state.note)
        assertEquals("L-9", state.lotNumber)
        assertEquals("2027-03-01", state.expiryDate)
    }

    @Test
    fun `el borrador se persiste al editar y se limpia al registrar`() = runTest {
        val handle = SavedStateHandle(mapOf("productId" to 1, "movementType" to "entry"))
        val vm = StockMovementViewModel(repository, handle)
        advanceUntilIdle()

        vm.selectType(MovementType.SALE)
        vm.onQuantityChange("4")
        vm.onReferenceChange("REC-2")
        vm.onNoteChange("venta mostrador")

        assertEquals("sale", handle.get<String>("draft_movement_type"))
        assertEquals("4", handle.get<String>("draft_movement_quantity"))
        assertEquals("REC-2", handle.get<String>("draft_movement_reference"))
        assertEquals("venta mostrador", handle.get<String>("draft_movement_note"))

        vm.submit()
        advanceUntilIdle()

        assertTrue(vm.state.value.done)
        assertFalse(handle.contains("draft_movement_quantity"))
        assertFalse(handle.contains("draft_movement_type"))
    }
}
