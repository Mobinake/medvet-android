package com.medvet.android.feature.stock

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.ProductEntity
import com.medvet.android.data.local.StockRules
import com.medvet.android.data.repository.InventoryRepository
import com.medvet.android.data.repository.MovementDraft
import com.medvet.android.data.repository.MovementProblem
import com.medvet.android.data.repository.MovementRules
import com.medvet.android.data.repository.MovementType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@StringRes
fun movementProblemRes(problem: MovementProblem): Int = when (problem) {
    MovementProblem.ENTRY_NOT_POSITIVE -> R.string.stock_error_entry_sign
    MovementProblem.EXIT_NOT_NEGATIVE -> R.string.stock_error_exit_sign
    MovementProblem.ADJUSTMENT_ZERO -> R.string.stock_error_adjustment_zero
    MovementProblem.INVALID_NUMBER -> R.string.stock_error_quantity_invalid
}

data class StockMovementUiState(
    val productId: Int,
    val type: MovementType = MovementType.ENTRY,
    val quantity: String = "",
    val reference: String = "",
    val note: String = "",
    val lotNumber: String = "",
    val expiryDate: String = "",
    val product: ProductEntity? = null,
    val hasBatches: Boolean = false,
    val submitting: Boolean = false,
    val errorRes: Int? = null,
    val errorDetail: String? = null,
    val done: Boolean = false,
) {
    val available: String get() = stockQuantityLabel(product?.stockQuantity)

    /** Stock que quedaria tras aplicar la cantidad escrita, o null si no es numerica. */
    val previewStock: BigDecimal?
        get() {
            val typed = MovementRules.parseQuantity(quantity) ?: return null
            val current = StockRules.parseQuantity(product?.stockQuantity)
            return MovementRules.resultingStock(current, type, typed)
        }

    val previewBelowMinimum: Boolean
        get() {
            val preview = previewStock ?: return false
            return preview < StockRules.parseQuantity(product?.minStock)
        }

    /** Pista de signo del formulario: la salida se registra negativa aunque se escriba en positivo. */
    @get:StringRes
    val quantityHintRes: Int?
        get() = when (type) {
            MovementType.SALE, MovementType.LOSS -> R.string.stock_movement_quantity_hint_sale
            MovementType.ADJUSTMENT -> R.string.stock_movement_quantity_hint_adjustment
            MovementType.ENTRY -> null
        }
}

@HiltViewModel
class StockMovementViewModel @Inject constructor(
    private val repository: InventoryRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val productId: Int = savedStateHandle.get<Int>(KEY_PRODUCT_ID) ?: 0
    private val initialType: MovementType =
        MovementType.fromWire(savedStateHandle.get<String>(KEY_TYPE).orEmpty()) ?: MovementType.ENTRY
    private val restored = restoreDraft()

    private val _state = MutableStateFlow(
        restored ?: StockMovementUiState(productId = productId, type = initialType),
    )
    val state: StateFlow<StockMovementUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeProduct(productId).collect { product ->
                _state.update { it.copy(product = product) }
            }
        }
        viewModelScope.launch {
            repository.observeBatches(productId).collect { batches ->
                _state.update { it.copy(hasBatches = batches.isNotEmpty()) }
            }
        }
    }

    private fun update(transform: (StockMovementUiState) -> StockMovementUiState) {
        val next = transform(_state.value)
        _state.value = next
        persist(next)
    }

    fun selectType(type: MovementType) = update {
        it.copy(type = type, errorRes = null, errorDetail = null)
    }

    fun onQuantityChange(value: String) = update {
        it.copy(quantity = value, errorRes = null, errorDetail = null)
    }

    fun onReferenceChange(value: String) = update { it.copy(reference = value) }

    fun onNoteChange(value: String) = update { it.copy(note = value) }

    fun onLotChange(value: String) = update { it.copy(lotNumber = value, errorRes = null) }

    fun onExpiryChange(value: String) = update {
        it.copy(expiryDate = value, errorRes = null)
    }

    /**
     * Valida signo/tipo igual que el servidor antes de gastar un viaje de red y manda la cantidad
     * ya firmada. Sin red la operacion falla visible: no se encola — #16
     */
    fun submit() {
        val current = _state.value
        if (current.submitting || current.done) return

        val typed = MovementRules.parseQuantity(current.quantity)
        if (typed == null) {
            _state.update { it.copy(errorRes = R.string.stock_error_quantity_invalid, errorDetail = null) }
            return
        }
        val signed = MovementRules.signedQuantity(current.type, typed)
        MovementRules.problem(current.type, signed)?.let { problem ->
            _state.update { it.copy(errorRes = movementProblemRes(problem), errorDetail = null) }
            return
        }
        val expiry = current.expiryDate.trim()
        // why: el vencimiento solo existe en las entradas; al cambiar a salida el campo queda
        // oculto y no debe rechazar un valor que ya no se va a enviar — #16
        if (current.type == MovementType.ENTRY && expiry.isNotEmpty() && !isIsoDate(expiry)) {
            _state.update { it.copy(errorRes = R.string.stock_error_invalid_date, errorDetail = null) }
            return
        }
        // why: un producto con lotes exige lote en las entradas (422 LOT_REQUIRED); se avisa antes
        // de ir al servidor y con el mismo criterio — #16
        if (current.type == MovementType.ENTRY && current.hasBatches && current.lotNumber.isBlank()) {
            _state.update {
                it.copy(errorRes = R.string.stock_error_lot_required_local, errorDetail = null)
            }
            return
        }

        val draft = MovementDraft(
            productId = current.productId,
            type = current.type,
            quantity = signed,
            reference = current.reference,
            note = current.note,
            lotNumber = current.lotNumber.takeIf { current.type == MovementType.ENTRY },
            expiryDate = expiry.takeIf { it.isNotEmpty() && current.type == MovementType.ENTRY },
        )

        _state.update { it.copy(submitting = true, errorRes = null, errorDetail = null) }
        viewModelScope.launch {
            repository.registerMovement(draft).fold(
                onSuccess = {
                    _state.update { it.copy(submitting = false, done = true) }
                    clearDraft()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            submitting = false,
                            errorRes = stockErrorRes(error),
                            errorDetail = stockErrorDetail(error),
                        )
                    }
                },
            )
        }
    }

    private fun restoreDraft(): StockMovementUiState? {
        if (!savedStateHandle.contains(KEY_DRAFT_QUANTITY)) return null
        val type = savedStateHandle.get<String>(KEY_DRAFT_TYPE)
            ?.let { MovementType.fromWire(it) }
            ?: initialType
        return StockMovementUiState(
            productId = productId,
            type = type,
            quantity = savedStateHandle.get<String>(KEY_DRAFT_QUANTITY).orEmpty(),
            reference = savedStateHandle.get<String>(KEY_DRAFT_REFERENCE).orEmpty(),
            note = savedStateHandle.get<String>(KEY_DRAFT_NOTE).orEmpty(),
            lotNumber = savedStateHandle.get<String>(KEY_DRAFT_LOT).orEmpty(),
            expiryDate = savedStateHandle.get<String>(KEY_DRAFT_EXPIRY).orEmpty(),
        )
    }

    private fun persist(state: StockMovementUiState) {
        savedStateHandle[KEY_DRAFT_TYPE] = state.type.wire
        savedStateHandle[KEY_DRAFT_QUANTITY] = state.quantity
        savedStateHandle[KEY_DRAFT_REFERENCE] = state.reference
        savedStateHandle[KEY_DRAFT_NOTE] = state.note
        savedStateHandle[KEY_DRAFT_LOT] = state.lotNumber
        savedStateHandle[KEY_DRAFT_EXPIRY] = state.expiryDate
    }

    private fun clearDraft() {
        listOf(
            KEY_DRAFT_TYPE, KEY_DRAFT_QUANTITY, KEY_DRAFT_REFERENCE, KEY_DRAFT_NOTE,
            KEY_DRAFT_LOT, KEY_DRAFT_EXPIRY,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private companion object {
        const val KEY_PRODUCT_ID = "productId"
        const val KEY_TYPE = "movementType"
        const val KEY_DRAFT_TYPE = "draft_movement_type"
        const val KEY_DRAFT_QUANTITY = "draft_movement_quantity"
        const val KEY_DRAFT_REFERENCE = "draft_movement_reference"
        const val KEY_DRAFT_NOTE = "draft_movement_note"
        const val KEY_DRAFT_LOT = "draft_movement_lot"
        const val KEY_DRAFT_EXPIRY = "draft_movement_expiry"
    }
}
