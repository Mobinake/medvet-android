package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import com.medvet.android.R
import com.medvet.android.data.remote.dto.InventoryCategoryDto
import com.medvet.android.data.remote.dto.InventoryUnitDto
import com.medvet.android.data.remote.dto.ProductDetailDto
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.testing.FakeInventoryApi
import com.medvet.android.testing.FakeInventoryDao
import com.medvet.android.testing.productDto
import com.medvet.android.testing.productEntity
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
class StockProductFormViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeInventoryApi()
    private val dao = FakeInventoryDao()
    private lateinit var repository: InventoryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = InventoryRepository(api, dao, Dispatchers.Unconfined)
        api.categories = listOf(InventoryCategoryDto(1, "Antibióticos"))
        api.units = listOf(InventoryUnitDto(1, "Caja"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `el alta manda el stock inicial y los campos del contrato`() = runTest {
        api.createdProduct = productDto(id = 1, name = "Amoxicilina 500 mg")
        val vm = StockProductFormViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        vm.onNameChange("Amoxicilina 500 mg")
        vm.selectCategory(1)
        vm.selectUnit(1)
        vm.onCostChange("10000")
        vm.onSaleChange("15000")
        vm.onMinStockChange("3")
        vm.onInitialStockChange("4")
        vm.onBarcodeChange("779123")
        vm.onMedicationChange(true)
        vm.save()
        advanceUntilIdle()

        val body = api.createdRequests.single()
        assertEquals("Amoxicilina 500 mg", body.name)
        assertEquals("4.00", body.stockQuantity)
        assertEquals("10000.00", body.costPrice)
        assertEquals("779123", body.barcode)
        assertTrue(body.isMedication)
        assertTrue(vm.state.value.saved)
        assertEquals("Amoxicilina 500 mg", dao.products.getValue(1).name)
    }

    @Test
    fun `sin nombre categoria o unidad no se manda nada`() = runTest {
        val vm = StockProductFormViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        vm.onNameChange("   ")
        vm.save()
        advanceUntilIdle()

        assertEquals(R.string.stock_required_fields, vm.state.value.errorRes)
        assertTrue(api.createdRequests.isEmpty())
    }

    @Test
    fun `un precio negativo se rechaza antes de la red`() = runTest {
        val vm = StockProductFormViewModel(repository, SavedStateHandle())
        advanceUntilIdle()

        vm.onNameChange("Amoxicilina")
        vm.selectCategory(1)
        vm.selectUnit(1)
        vm.onCostChange("-1")
        vm.save()
        advanceUntilIdle()

        assertEquals(R.string.stock_invalid_number, vm.state.value.errorRes)
        assertTrue(api.createdRequests.isEmpty())
    }

    @Test
    fun `en edicion no se aceptan cambios ni guardado hasta cargar el producto`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, name = "Amoxicilina 500 mg")))
        // Repositorio con el dispatcher de test: la carga no corre hasta avanzar el scheduler.
        val slowRepository = InventoryRepository(api, dao, dispatcher)
        val vm = StockProductFormViewModel(
            slowRepository,
            SavedStateHandle(mapOf("productId" to 1)),
        )
        assertTrue(vm.state.value.loading)

        vm.onNameChange("nombre pisado")
        vm.selectCategory(9)
        vm.save()

        assertEquals("", vm.state.value.name)
        assertNull(vm.state.value.categoryId)
        assertTrue(api.patchRequests.isEmpty())

        advanceUntilIdle()
        assertFalse(vm.state.value.loading)
        assertEquals("Amoxicilina 500 mg", vm.state.value.name)
    }

    @Test
    fun `en edicion el stock no es editable y el aviso esta visible`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, name = "Amoxicilina 500 mg")))
        api.detail = ProductDetailDto(product = productDto(id = 1, name = "Amoxicilina 500 mg"))

        val vm = StockProductFormViewModel(repository, SavedStateHandle(mapOf("productId" to 1)))
        advanceUntilIdle()

        assertTrue(vm.state.value.isEdit)
        assertFalse("en edicion no se edita el stock", vm.state.value.canEditStock)
        assertEquals("Amoxicilina 500 mg", vm.state.value.name)
        assertEquals("3.00", vm.state.value.minStock)

        vm.onSaleChange("16000")
        vm.save()
        advanceUntilIdle()

        assertTrue("el alta no debe llamarse en edicion", api.createdRequests.isEmpty())
        val patch = api.patchRequests.single()
        assertEquals(1, patch.first)
        assertEquals("Amoxicilina 500 mg", patch.second.name)
        assertEquals("16000.00", patch.second.salePrice)
        // why: el barcode vacio se manda null a proposito para limpiarlo en el servidor — #16
        assertNull(patch.second.barcode)
    }

    @Test
    fun `restaura el borrador del alta al recrear el viewmodel`() = runTest {
        val handle = SavedStateHandle(
            mapOf(
                "draft_product_name" to "Amoxicilina 500 mg",
                "draft_product_category_id" to 1,
                "draft_product_unit_id" to 1,
                "draft_product_description" to "Caja x 20",
                "draft_product_cost_price" to "10000",
                "draft_product_sale_price" to "15000",
                "draft_product_min_stock" to "3",
                "draft_product_initial_stock" to "4",
                "draft_product_barcode" to "779123",
                "draft_product_is_medication" to true,
            ),
        )

        val vm = StockProductFormViewModel(repository, handle)
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.loading)
        assertTrue(state.catalogReady)
        assertEquals("Amoxicilina 500 mg", state.name)
        assertEquals(1, state.categoryId)
        assertEquals(1, state.unitId)
        assertEquals("Caja x 20", state.description)
        assertEquals("10000", state.costPrice)
        assertEquals("15000", state.salePrice)
        assertEquals("3", state.minStock)
        assertEquals("4", state.initialStock)
        assertEquals("779123", state.barcode)
        assertTrue(state.isMedication)
        assertTrue(api.createdRequests.isEmpty())
    }

    @Test
    fun `en edicion el borrador restaurado no se pisa con el producto cargado`() = runTest {
        dao.upsertProducts(listOf(productEntity(id = 1, name = "Producto del servidor")))
        val handle = SavedStateHandle(
            mapOf(
                "productId" to 1,
                "draft_product_name" to "Borrador local",
                "draft_product_sale_price" to "16000",
            ),
        )

        val vm = StockProductFormViewModel(repository, handle)
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertEquals("Borrador local", vm.state.value.name)
        assertEquals("16000", vm.state.value.salePrice)
    }

    @Test
    fun `cada edicion persiste el borrador y guardar lo limpia`() = runTest {
        api.createdProduct = productDto(id = 1, name = "Amoxicilina 500 mg")
        val handle = SavedStateHandle()
        val vm = StockProductFormViewModel(repository, handle)
        advanceUntilIdle()

        vm.onNameChange("Amoxicilina 500 mg")
        vm.selectCategory(1)
        vm.selectUnit(1)
        vm.onCostChange("10000")
        vm.selectUnit(1)
        vm.onMedicationChange(true)

        assertEquals("Amoxicilina 500 mg", handle.get<String>("draft_product_name"))
        assertEquals(1, handle.get<Int>("draft_product_category_id"))
        assertEquals("10000", handle.get<String>("draft_product_cost_price"))
        assertEquals(true, handle.get<Boolean>("draft_product_is_medication"))

        vm.save()
        advanceUntilIdle()

        assertTrue(vm.state.value.saved)
        assertFalse(handle.contains("draft_product_name"))
        assertFalse(handle.contains("draft_product_cost_price"))
    }
}
