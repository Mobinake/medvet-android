package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.InventoryCategoryEntity
import com.medvet.android.data.local.InventoryUnitEntity
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.data.repository.ProductDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StockProductFormUiState(
    val productId: Int? = null,
    val name: String = "",
    val categoryId: Int? = null,
    val unitId: Int? = null,
    val description: String = "",
    val costPrice: String = "",
    val salePrice: String = "",
    val minStock: String = "",
    val initialStock: String = "",
    val barcode: String = "",
    val isMedication: Boolean = false,
    val categories: List<InventoryCategoryEntity> = emptyList(),
    val units: List<InventoryUnitEntity> = emptyList(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
    val saved: Boolean = false,
) {
    val isEdit: Boolean get() = productId != null

    /**
     * why: en edicion el stock no se toca — el servidor rechaza `stock_quantity` en el PATCH con
     * `422 INVALID_STOCK_MOVEMENT`; la UI oculta el campo y muestra el aviso de movimientos — #16
     */
    val canEditStock: Boolean get() = productId == null

    val catalogReady: Boolean get() = categories.isNotEmpty() && units.isNotEmpty()
}

@HiltViewModel
class StockProductFormViewModel @Inject constructor(
    private val repository: InventoryRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val productId: Int? = savedStateHandle.get<Int>(KEY_PRODUCT_ID)

    private val _state = MutableStateFlow(StockProductFormUiState(productId = productId))
    val state: StateFlow<StockProductFormUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeCategories().collect { rows ->
                _state.update { current -> current.copy(categories = rows) }
            }
        }
        viewModelScope.launch {
            repository.observeUnits().collect { rows ->
                _state.update { current -> current.copy(units = rows) }
            }
        }
        viewModelScope.launch {
            repository.refreshCategories()
            repository.refreshUnits()
        }
        if (productId == null) {
            _state.update { it.copy(loading = false) }
        } else {
            loadProduct(productId)
        }
    }

    /**
     * why: en edicion, mutar el formulario antes de que llegue el producto guardaria defaults
     * encima de los datos reales; hasta que termine la carga se ignora la edicion — #16
     */
    private fun editable(update: (StockProductFormUiState) -> StockProductFormUiState) {
        _state.update { current -> if (current.loading) current else update(current) }
    }

    fun onNameChange(value: String) = editable { it.copy(name = value, errorRes = null) }

    fun onDescriptionChange(value: String) = editable { it.copy(description = value) }

    fun onCostChange(value: String) = editable { it.copy(costPrice = value, errorRes = null) }

    fun onSaleChange(value: String) = editable { it.copy(salePrice = value, errorRes = null) }

    fun onMinStockChange(value: String) = editable { it.copy(minStock = value, errorRes = null) }

    fun onInitialStockChange(value: String) = editable { it.copy(initialStock = value, errorRes = null) }

    fun onBarcodeChange(value: String) = editable { it.copy(barcode = value) }

    fun onMedicationChange(value: Boolean) = editable { it.copy(isMedication = value) }

    fun selectCategory(id: Int) = editable { it.copy(categoryId = id, errorRes = null) }

    fun selectUnit(id: Int) = editable { it.copy(unitId = id, errorRes = null) }

    fun save() {
        val current = _state.value
        if (current.loading || current.saving || current.saved) return

        if (current.name.isBlank() || current.categoryId == null || current.unitId == null) {
            _state.update { it.copy(errorRes = R.string.stock_required_fields, errorDetail = null) }
            return
        }
        val cost = parseAmount(current.costPrice)
        val sale = parseAmount(current.salePrice)
        val minStock = parseAmount(current.minStock)
        val initial = parseAmount(current.initialStock)
        if (cost == null || sale == null || minStock == null || initial == null) {
            _state.update { it.copy(errorRes = R.string.stock_invalid_number, errorDetail = null) }
            return
        }

        val draft = ProductDraft(
            name = current.name,
            categoryId = current.categoryId,
            unitId = current.unitId,
            description = current.description,
            costPrice = cost.toPlainString(),
            salePrice = sale.toPlainString(),
            // why: el stock inicial solo se manda en el alta; en edicion el DTO ni lo declara — #16
            stockQuantity = if (current.isEdit) "0.00" else initial.toPlainString(),
            minStock = minStock.toPlainString(),
            barcode = current.barcode,
            isMedication = current.isMedication,
        )

        _state.update { it.copy(saving = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            val result = if (current.isEdit && current.productId != null) {
                repository.updateProduct(current.productId, draft)
            } else {
                repository.createProduct(draft)
            }
            result.fold(
                onSuccess = {
                    _state.update { it.copy(saving = false, saved = true) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            saving = false,
                            errorRes = stockErrorRes(error),
                            errorDetail = stockErrorDetail(error),
                        )
                    }
                },
            )
        }
    }

    private fun loadProduct(id: Int) {
        viewModelScope.launch {
            // why: se refresca primero el detalle para abrir con los valores del servidor; si no hay
            // red queda lo ultimo cacheado — #16
            repository.refreshProductDetail(id)
            val product = repository.observeProduct(id).first()
            if (product == null) {
                _state.update { it.copy(loading = false, errorRes = R.string.error_not_found) }
                return@launch
            }
            _state.update {
                it.copy(
                    name = product.name,
                    categoryId = product.categoryId,
                    unitId = product.unitId,
                    description = product.description.orEmpty(),
                    costPrice = product.costPrice,
                    salePrice = product.salePrice,
                    minStock = product.minStock,
                    initialStock = "",
                    barcode = product.barcode.orEmpty(),
                    isMedication = product.isMedication,
                    loading = false,
                )
            }
        }
    }

    /** Vacio cuenta como 0; negativo o no numerico es invalido (el server exige ge=0). */
    private fun parseAmount(text: String): BigDecimal? {
        val clean = text.trim().replace(',', '.')
        if (clean.isBlank()) return BigDecimal.ZERO.setScale(2)
        val value = clean.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return value.setScale(2, java.math.RoundingMode.HALF_UP)
    }

    private companion object {
        const val KEY_PRODUCT_ID = "productId"
    }
}
