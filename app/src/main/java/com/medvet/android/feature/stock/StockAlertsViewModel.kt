package com.medvet.android.feature.stock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.ExpiringBatchRow
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.InventoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StockAlertsUiState(
    val lowStock: List<ProductEntity> = emptyList(),
    val expiring: List<ExpiringBatchRow> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
) {
    val isEmpty: Boolean get() = lowStock.isEmpty() && expiring.isEmpty()
}

@HiltViewModel
class StockAlertsViewModel @Inject constructor(
    private val repository: InventoryRepository,
) : ViewModel() {
    private val limit: String = LocalDate.now().plusDays(StockRules.EXPIRING_DAYS).toString()

    private val _state = MutableStateFlow(StockAlertsUiState())
    val state: StateFlow<StockAlertsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.observeLowStock(),
                repository.observeExpiringBatches(limit),
            ) { low, expiring -> low to expiring }
                .collect { (low, expiring) ->
                    _state.update {
                        it.copy(lowStock = low, expiring = expiring, loading = false)
                    }
                }
        }
        refresh()
    }

    /** Refresca las alertas del servidor; sin red se sigue mostrando lo ultimo cacheado. */
    fun refresh() {
        _state.update { it.copy(refreshing = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.refreshAlerts()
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

    fun daysLeft(row: ExpiringBatchRow): Long = StockRules.daysUntilExpiry(row.expiryDate)
}
