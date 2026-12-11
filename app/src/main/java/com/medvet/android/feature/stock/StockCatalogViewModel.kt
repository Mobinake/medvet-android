package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.InventoryCategoryEntity
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.InventoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StockCatalogUiState(
    val query: String = "",
    val categoryId: Int? = null,
    val products: List<ProductEntity> = emptyList(),
    val categories: List<InventoryCategoryEntity> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
) {
    /** Productos por debajo del minimo; alimenta el contador y el badge de la fila. */
    val lowStockCount: Int get() = products.count { it.isLowStock() }
}

/** Badge de la fila: mismo criterio que `/inventory/alerts` (stock < minimo, producto activo). */
fun ProductEntity.isLowStock(): Boolean =
    StockRules.isLowStock(stockQuantity, minStock, active)

private data class StockFilter(val query: String, val categoryId: Int?)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StockCatalogViewModel @Inject constructor(
    private val repository: InventoryRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        StockCatalogUiState(
            query = savedStateHandle[KEY_QUERY] ?: "",
            categoryId = savedStateHandle[KEY_CATEGORY],
        ),
    )
    val state: StateFlow<StockCatalogUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state
                .map { StockFilter(it.query, it.categoryId) }
                .distinctUntilChanged()
                .flatMapLatest { filter -> repository.observeProducts(filter.query, filter.categoryId) }
                .collect { rows ->
                    _state.update { it.copy(products = rows, loading = false) }
                }
        }
        viewModelScope.launch {
            repository.observeCategories().collect { rows ->
                _state.update { it.copy(categories = rows) }
            }
        }
        refresh()
    }

    fun onQueryChange(value: String) {
        savedStateHandle[KEY_QUERY] = value
        _state.update { it.copy(query = value, errorRes = null, errorDetail = null) }
    }

    fun selectCategory(categoryId: Int?) {
        savedStateHandle[KEY_CATEGORY] = categoryId
        _state.update { it.copy(categoryId = categoryId, errorRes = null, errorDetail = null) }
    }

    /**
     * why: el catalogo se lee de Room; el refresco es best-effort. Sin red se sigue mostrando el
     * ultimo cache con un aviso, no una pantalla vacia — #16
     */
    fun refresh() {
        _state.update { it.copy(refreshing = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.refreshCategories()
            repository.refreshProducts()
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            refreshing = false,
                            loading = false,
                            errorRes = R.string.stock_offline_warning,
                            errorDetail = stockErrorDetail(error),
                        )
                    }
                }
                .onSuccess {
                    _state.update { it.copy(refreshing = false, loading = false) }
                }
        }
    }

    private companion object {
        const val KEY_QUERY = "stock_query"
        const val KEY_CATEGORY = "stock_category"
    }
}
