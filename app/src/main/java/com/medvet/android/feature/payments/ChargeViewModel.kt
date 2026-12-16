package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.medvet.android.R
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.repository.AdjustmentProblem
import com.medvet.android.data.repository.PaymentDraft
import com.medvet.android.data.repository.PaymentInstallmentDraft
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.ChargeRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChargeReceipt(
    val paymentId: Int,
    val invoiceNumber: String?,
    val pendingTimbrado: Boolean,
    val total: String,
    val installment: Int,
)

data class ChargeUiState(
    val serviceIds: List<Int> = emptyList(),
    val clientId: Int = 0,
    val clientName: String = "",
    val total: String = "0.00",
    val installment: Int = 1,
    val installmentValues: List<String> = emptyList(),
    val adjustment: String = "",
    val totalFinal: String = "0.00",
    val note: String = "",
    val methods: List<PaymentMethodEntity> = emptyList(),
    val selectedMethodId: Int? = null,
    val adjustmentErrorRes: Int? = null,
    val errorRes: Int? = null,
    val submitting: Boolean = false,
    val loadingMethods: Boolean = false,
    val receipt: ChargeReceipt? = null,
)

@HiltViewModel
class ChargeViewModel @Inject constructor(
    private val repository: PaymentRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val route: ChargeRoute = savedStateHandle.toRoute()
    private val serviceIds: List<Int> = route.serviceIds
        .split(',')
        .mapNotNull { it.trim().toIntOrNull() }
    private val total: BigDecimal = PaymentMath.parseMoney(route.total)
    private val restored = restoreDraft()

    private val _state = MutableStateFlow(
        restored ?: ChargeUiState(
            serviceIds = serviceIds,
            clientId = route.clientId,
            clientName = route.clientName,
            total = PaymentMath.formatMoney(total),
            installmentValues = PaymentMath.installmentValues(total, 1),
            totalFinal = PaymentMath.formatMoney(total),
            errorRes = if (serviceIds.isEmpty()) R.string.payment_error_no_services else null,
        ),
    )
    val state: StateFlow<ChargeUiState> = _state.asStateFlow()

    init {
        if (restored != null) recalculate()
        viewModelScope.launch {
            repository.observePaymentMethods().collect { methods -> applyMethods(methods) }
        }
        loadMethods()
    }

    fun setInstallment(value: Int) {
        if (value !in PaymentMath.INSTALLMENTS) return
        _state.update { it.copy(installment = value, errorRes = null) }
        recalculate()
        persistDraft()
    }

    fun onAdjustmentChange(value: String) {
        _state.update { it.copy(adjustment = value, adjustmentErrorRes = null, errorRes = null) }
        recalculate()
        persistDraft()
    }

    fun onNoteChange(value: String) {
        _state.update { it.copy(note = value) }
        persistDraft()
    }

    fun selectMethod(id: Int) {
        _state.update { it.copy(selectedMethodId = id, errorRes = null) }
        persistDraft()
    }

    fun createMethod(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.createPaymentMethod(name).fold(
                onSuccess = { method ->
                    _state.update { it.copy(selectedMethodId = method.id, errorRes = null) }
                    persistDraft()
                },
                onFailure = { error ->
                    _state.update { it.copy(errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    fun confirm() {
        val current = _state.value
        if (current.submitting || current.receipt != null) return
        if (current.serviceIds.isEmpty()) {
            _state.update { it.copy(errorRes = R.string.payment_error_no_services) }
            return
        }
        val methodId = current.selectedMethodId
        if (methodId == null) {
            _state.update { it.copy(errorRes = R.string.payment_error_payment_method_required) }
            return
        }
        val parsed = parseAdjustment(current)
        if (parsed is ParsedAdjustment.Invalid) {
            _state.update { it.copy(errorRes = R.string.payment_adjustment_invalid) }
            return
        }
        val value = (parsed as? ParsedAdjustment.Value)?.amount
        when (PaymentMath.adjustmentProblem(total, value)) {
            AdjustmentProblem.EXCEEDS_TOTAL -> {
                _state.update { it.copy(errorRes = R.string.payment_adjustment_exceeds) }
                return
            }
            AdjustmentProblem.NEGATIVE_TOTAL -> {
                _state.update { it.copy(errorRes = R.string.payment_adjustment_negative) }
                return
            }
            null -> Unit
        }

        _state.update { it.copy(submitting = true, errorRes = null) }
        viewModelScope.launch {
            val draft = PaymentDraft(
                serviceIds = current.serviceIds,
                installment = current.installment,
                discountOrIncrease = value?.let { PaymentMath.formatMoney(it) },
                note = current.note,
                // why: el cobro registra la primera cuota con el medio elegido; las restantes se
                // agregan desde el detalle (PATCH) — decision de UX documentada en el commit — #14
                payments = listOf(
                    PaymentInstallmentDraft(methodId, LocalDate.now().toString()),
                ),
            )
            repository.createPayment(draft).fold(
                onSuccess = { dto ->
                    _state.update {
                        it.copy(
                            submitting = false,
                            receipt = ChargeReceipt(
                                paymentId = dto.id,
                                invoiceNumber = dto.invoice?.number,
                                pendingTimbrado = dto.invoicePendingTimbrado,
                                total = dto.total,
                                installment = dto.installment,
                            ),
                        )
                    }
                    clearDraft()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(submitting = false, errorRes = paymentErrorRes(error))
                    }
                },
            )
        }
    }

    private fun loadMethods() {
        _state.update { it.copy(loadingMethods = true) }
        viewModelScope.launch {
            repository.refreshPaymentMethods()
                .onFailure { error ->
                    _state.update {
                        it.copy(loadingMethods = false, errorRes = paymentErrorRes(error))
                    }
                }
                .onSuccess { _state.update { it.copy(loadingMethods = false) } }
        }
    }

    private fun applyMethods(methods: List<PaymentMethodEntity>) {
        _state.update { current ->
            val selected = current.selectedMethodId
                ?: methods.firstOrNull()?.id
            current.copy(methods = methods, selectedMethodId = selected)
        }
    }

    /**
     * Recalcula el total final y el desglose de cuotas sobre ese total.
     *
     * why: las cuotas se cobran sobre el total con descuento/recargo aplicado; calcularlas con el
     * `total` base dejaba un desglose que no sumaba lo que se registra — #77
     */
    private fun recalculate() {
        _state.update { current ->
            val parsed = parseAdjustment(current)
            if (parsed is ParsedAdjustment.Invalid) {
                current.copy(
                    adjustmentErrorRes = R.string.payment_adjustment_invalid,
                    installmentValues = PaymentMath.installmentValues(
                        PaymentMath.parseMoney(current.totalFinal),
                        current.installment,
                    ),
                )
            } else {
                val value = (parsed as? ParsedAdjustment.Value)?.amount
                val problem = PaymentMath.adjustmentProblem(total, value)
                val errorRes = when (problem) {
                    AdjustmentProblem.EXCEEDS_TOTAL -> R.string.payment_adjustment_exceeds
                    AdjustmentProblem.NEGATIVE_TOTAL -> R.string.payment_adjustment_negative
                    null -> null
                }
                // why: con un ajuste rechazado se conserva el ultimo total final valido para que
                // el desglose siga cerrando contra lo que se va a cobrar — #77
                val totalFinal = if (errorRes == null) {
                    PaymentMath.totalFinal(total, value)
                } else {
                    PaymentMath.parseMoney(current.totalFinal)
                }
                current.copy(
                    adjustmentErrorRes = errorRes,
                    totalFinal = PaymentMath.formatMoney(totalFinal),
                    installmentValues = PaymentMath.installmentValues(totalFinal, current.installment),
                )
            }
        }
    }

    private fun parseAdjustment(state: ChargeUiState): ParsedAdjustment {
        if (state.adjustment.isBlank()) return ParsedAdjustment.Blank
        val amount = PaymentMath.parseAdjustment(state.adjustment)
            ?: return ParsedAdjustment.Invalid
        return ParsedAdjustment.Value(amount)
    }

    private fun restoreDraft(): ChargeUiState? {
        if (!savedStateHandle.contains(KEY_DRAFT_INSTALLMENT)) return null
        val installment = savedStateHandle.get<Int>(KEY_DRAFT_INSTALLMENT)
            ?.takeIf { it in PaymentMath.INSTALLMENTS }
            ?: 1
        return ChargeUiState(
            serviceIds = serviceIds,
            clientId = route.clientId,
            clientName = route.clientName,
            total = PaymentMath.formatMoney(total),
            installment = installment,
            installmentValues = PaymentMath.installmentValues(total, installment),
            adjustment = savedStateHandle.get<String>(KEY_DRAFT_ADJUSTMENT).orEmpty(),
            totalFinal = PaymentMath.formatMoney(total),
            note = savedStateHandle.get<String>(KEY_DRAFT_NOTE).orEmpty(),
            selectedMethodId = savedStateHandle.get<Int>(KEY_DRAFT_METHOD_ID),
            errorRes = if (serviceIds.isEmpty()) R.string.payment_error_no_services else null,
        )
    }

    private fun persistDraft() {
        val current = _state.value
        savedStateHandle[KEY_DRAFT_INSTALLMENT] = current.installment
        savedStateHandle[KEY_DRAFT_ADJUSTMENT] = current.adjustment
        savedStateHandle[KEY_DRAFT_NOTE] = current.note
        savedStateHandle[KEY_DRAFT_METHOD_ID] = current.selectedMethodId
    }

    private fun clearDraft() {
        listOf(
            KEY_DRAFT_INSTALLMENT, KEY_DRAFT_ADJUSTMENT, KEY_DRAFT_NOTE, KEY_DRAFT_METHOD_ID,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private sealed interface ParsedAdjustment {
        data object Blank : ParsedAdjustment
        data object Invalid : ParsedAdjustment
        data class Value(val amount: BigDecimal) : ParsedAdjustment
    }

    private companion object {
        const val KEY_DRAFT_INSTALLMENT = "draft_charge_installment"
        const val KEY_DRAFT_ADJUSTMENT = "draft_charge_adjustment"
        const val KEY_DRAFT_NOTE = "draft_charge_note"
        const val KEY_DRAFT_METHOD_ID = "draft_charge_method_id"
    }
}
