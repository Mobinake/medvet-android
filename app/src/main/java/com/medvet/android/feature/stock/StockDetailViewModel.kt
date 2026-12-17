package com.medvet.android.feature.stock

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockBatchEntity
import com.medvet.android.data.local.StockMovementEntity
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.InventoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StockDetailUiState(
    val productId: Int,
    val product: ProductEntity? = null,
    val batches: List<StockBatchEntity> = emptyList(),
    val movements: List<StockMovementEntity> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
    val deactivated: Boolean = false,
) {
    val isLowStock: Boolean get() = product?.isLowStock() == true

    /** Primer lote que el servidor descontaria por FIFO. */
    val fifoBatchId: Int? get() = StockRules.fifoFirst(batches)?.id
}

@HiltViewModel
class StockDetailViewModel @Inject constructor(
    private val repository: InventoryRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val productId: Int = savedStateHandle.get<Int>(KEY_PRODUCT_ID) ?: 0

    private val _state = MutableStateFlow(StockDetailUiState(productId = productId))
    val state: StateFlow<StockDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeProduct(productId).collect { product ->
                _state.update { it.copy(product = product, loading = product == null && it.loading) }
            }
        }
        viewModelScope.launch {
            repository.observeBatches(productId).collect { rows ->
                _state.update { it.copy(batches = rows) }
            }
        }
        viewModelScope.launch {
            repository.observeMovements(productId).collect { rows ->
                _state.update { it.copy(movements = rows) }
            }
        }
        refresh()
    }

    /** Trae lotes FIFO y los ultimos 50 movimientos; sin red queda lo cacheado. */
    fun refresh() {
        _state.update { it.copy(refreshing = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.refreshProductDetail(productId)
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            refreshing = false,
                            loading = false,
                            errorRes = stockReadErrorRes(error, hasCache = it.product != null),
                            errorDetail = stockErrorDetail(error),
                        )
                    }
                }
                .onSuccess {
                    _state.update { it.copy(refreshing = false, loading = false) }
                }
        }
    }

    /** Baja logica: el servidor rechaza DELETE si el producto tiene lotes o movimientos. */
    fun deactivate() {
        val current = _state.value
        if (current.product == null || current.refreshing) return
        _state.update { it.copy(refreshing = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.deactivateProduct(productId).fold(
                onSuccess = {
                    _state.update { it.copy(refreshing = false, deactivated = true) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            refreshing = false,
                            errorRes = stockErrorRes(error),
                            errorDetail = stockErrorDetail(error),
                        )
                    }
                },
            )
        }
    }

    private companion object {
        const val KEY_PRODUCT_ID = "productId"
    }
}
