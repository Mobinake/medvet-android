package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.medvet.android.R
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.repository.AdjustmentProblem
import com.medvet.android.data.repository.PaymentAdjustmentDraft
import com.medvet.android.data.repository.PaymentDraft
import com.medvet.android.data.repository.PaymentInstallmentDraft
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.ChargeRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.Clock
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

data class ChargeAdjustmentInput(
    val key: Int,
    val description: String = "",
    val amount: String = "",
)

data class ChargeUiState(
    val serviceIds: List<Int> = emptyList(),
    val clientId: Int = 0,
    val clientName: String = "",
    val total: String = "0.00",
    val installment: Int = 1,
    val installmentValues: List<String> = emptyList(),
    val useFreeAmount: Boolean = false,
    val freeAmount: String = "",
    val adjustment: String = "",
    val adjustments: List<ChargeAdjustmentInput> = emptyList(),
    val reference: String = "",
    val totalFinal: String = "0.00",
    val note: String = "",
    val methods: List<PaymentMethodEntity> = emptyList(),
    val selectedMethodId: Int? = null,
    val adjustmentErrorRes: Int? = null,
    val freeAmountErrorRes: Int? = null,
    val errorRes: Int? = null,
    val submitting: Boolean = false,
    val loadingMethods: Boolean = false,
    val receipt: ChargeReceipt? = null,
)

@HiltViewModel
class ChargeViewModel @Inject constructor(
    private val repository: PaymentRepository,
    private val savedStateHandle: SavedStateHandle,
    private val clock: Clock,
) : ViewModel() {
    private val route: ChargeRoute = savedStateHandle.toRoute()
    private val serviceIds: List<Int> = route.serviceIds
        .split(',')
        .mapNotNull { it.trim().toIntOrNull() }
    private val total: BigDecimal = PaymentMath.parseMoney(route.total)
    private val restored = restoreDraft()
    private var nextAdjustmentKey: Int = restored?.adjustments?.size ?: 0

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

    /** Alterna entre cuotas fijas 1x..6x y un abono parcial de monto libre. */
    fun setFreeAmountMode(enabled: Boolean) {
        _state.update { it.copy(useFreeAmount = enabled, errorRes = null) }
        recalculate()
        persistDraft()
    }

    fun onFreeAmountChange(value: String) {
        _state.update { it.copy(freeAmount = value, errorRes = null) }
        recalculate()
        persistDraft()
    }

    fun onReferenceChange(value: String) {
        _state.update { it.copy(reference = value) }
        persistDraft()
    }

    fun onAdjustmentChange(value: String) {
        _state.update { it.copy(adjustment = value, adjustmentErrorRes = null, errorRes = null) }
        recalculate()
        persistDraft()
    }

    fun addAdjustment() {
        _state.update { current ->
            current.copy(
                adjustments = current.adjustments + ChargeAdjustmentInput(nextAdjustmentKey++),
            )
        }
        persistDraft()
    }

    fun onAdjustmentDescriptionChange(key: Int, value: String) {
        _state.update { current ->
            current.copy(
                adjustments = current.adjustments.map { row ->
                    if (row.key == key) row.copy(description = value) else row
                },
            )
        }
        recalculate()
        persistDraft()
    }

    fun onAdjustmentAmountChange(key: Int, value: String) {
        _state.update { current ->
            current.copy(
                adjustments = current.adjustments.map { row ->
                    if (row.key == key) row.copy(amount = value) else row
                },
            )
        }
        recalculate()
        persistDraft()
    }

    fun removeAdjustment(key: Int) {
        _state.update { current ->
            current.copy(adjustments = current.adjustments.filterNot { it.key == key })
        }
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
        recalculate()
        val validated = _state.value
        validated.adjustmentErrorRes?.let { res ->
            _state.update { it.copy(errorRes = res) }
            return
        }
        val legacy = (parseAdjustment(validated) as? ParsedAdjustment.Value)?.amount
        val parsedAdjustments = parseAdjustments(validated)
        val freeAmount = if (validated.useFreeAmount) {
            val raw = validated.freeAmount.trim()
            val parsed = PaymentMath.parseAdjustment(raw)
            if (parsed == null || parsed.signum() <= 0) {
                _state.update { it.copy(errorRes = R.string.payment_partial_invalid) }
                return
            }
            val totalFinal = PaymentMath.parseMoney(validated.totalFinal)
            if (parsed > totalFinal) {
                _state.update { it.copy(errorRes = R.string.payment_partial_exceeds) }
                return
            }
            parsed
        } else {
            null
        }

        _state.update { it.copy(submitting = true, errorRes = null) }
        viewModelScope.launch {
            val draft = PaymentDraft(
                serviceIds = validated.serviceIds,
                installment = if (validated.useFreeAmount) 1 else validated.installment,
                discountOrIncrease = legacy?.let { PaymentMath.formatMoney(it) },
                adjustments = parsedAdjustments.amounts.map { (description, amount) ->
                    PaymentAdjustmentDraft(
                        description = description.take(255),
                        amount = PaymentMath.formatMoney(amount),
                    )
                },
                note = validated.note,
                // why: el cobro registra la primera cuota o el abono libre con el medio elegido;
                // las cuotas restantes se agregan desde el detalle (PATCH) — #14 #148
                payments = listOf(
                    PaymentInstallmentDraft(
                        paymentMethodId = methodId,
                        date = LocalDate.now(clock).toString(),
                        amount = freeAmount?.let { PaymentMath.formatMoney(it) },
                        reference = validated.reference.trim().take(100),
                    ),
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
     * why: los ajustes granulares suman al total final junto con el ajuste general legado y los
     * importes se recalculan en servidor sobre la misma suma — #148
     */
    private fun recalculate() {
        _state.update { current ->
            val parsed = parseAdjustment(current)
            val parsedAdjustments = parseAdjustments(current)
            val errorRes: Int? = when {
                parsed is ParsedAdjustment.Invalid -> R.string.payment_adjustment_invalid
                parsedAdjustments.errorRes != null -> parsedAdjustments.errorRes
                else -> {
                    val legacyValue = (parsed as? ParsedAdjustment.Value)?.amount
                    val problem = when {
                        parsedAdjustments.amounts.isNotEmpty() -> {
                            val candidate = totalWithGranular(legacyValue, parsedAdjustments.amounts)
                            if (candidate < BigDecimal.ZERO) AdjustmentProblem.NEGATIVE_TOTAL else null
                        }
                        else -> PaymentMath.adjustmentProblem(total, legacyValue)
                    }
                    when (problem) {
                        AdjustmentProblem.EXCEEDS_TOTAL -> R.string.payment_adjustment_exceeds
                        AdjustmentProblem.NEGATIVE_TOTAL -> R.string.payment_adjustment_negative
                        null -> null
                    }
                }
            }
            // why: con un ajuste rechazado se conserva el ultimo total final valido para que
            // el desglose siga cerrando contra lo que se va a cobrar — #77
            val totalFinal = if (errorRes == null) {
                totalWithGranular(
                    (parsed as? ParsedAdjustment.Value)?.amount,
                    parsedAdjustments.amounts,
                )
            } else {
                PaymentMath.parseMoney(current.totalFinal)
            }
            val freeError = freeAmountProblem(current, totalFinal)
            current.copy(
                adjustmentErrorRes = errorRes,
                freeAmountErrorRes = freeError,
                totalFinal = PaymentMath.formatMoney(totalFinal),
                installmentValues = PaymentMath.installmentValues(totalFinal, current.installment),
            )
        }
    }

    private fun totalWithGranular(
        legacy: BigDecimal?,
        adjustments: List<Pair<String, BigDecimal>>,
    ): BigDecimal {
        val extra = adjustments.sumOf { it.second }
        return PaymentMath.totalFinal(PaymentMath.totalFinal(total, legacy), extra)
    }

    private fun freeAmountProblem(current: ChargeUiState, totalFinal: BigDecimal): Int? {
        if (!current.useFreeAmount) return null
        val raw = current.freeAmount.trim()
        if (raw.isBlank()) return null
        val parsed = PaymentMath.parseAdjustment(raw)
            ?: return R.string.payment_partial_invalid
        if (parsed.signum() <= 0) return R.string.payment_partial_invalid
        if (parsed > totalFinal) return R.string.payment_partial_exceeds
        return null
    }

    private fun parseAdjustment(state: ChargeUiState): ParsedAdjustment {
        if (state.adjustment.isBlank()) return ParsedAdjustment.Blank
        val amount = PaymentMath.parseAdjustment(state.adjustment)
            ?: return ParsedAdjustment.Invalid
        return ParsedAdjustment.Value(amount)
    }

    private fun parseAdjustments(state: ChargeUiState): ParsedGranularAdjustments {
        val parsed = mutableListOf<Pair<String, BigDecimal>>()
        for (row in state.adjustments) {
            val description = row.description.trim()
            val amountText = row.amount.trim()
            // why: una fila agregada por la UI y dejada en blanco no es un ajuste — #148
            if (description.isEmpty() && amountText.isEmpty()) continue
            if (description.isEmpty()) {
                return ParsedGranularAdjustments(errorRes = R.string.payment_adjustment_description_required)
            }
            val amount = PaymentMath.parseAdjustment(amountText)
                ?: return ParsedGranularAdjustments(errorRes = R.string.payment_adjustment_invalid)
            if (amount.signum() == 0) {
                return ParsedGranularAdjustments(errorRes = R.string.payment_adjustment_zero)
            }
            parsed += description to amount
        }
        return ParsedGranularAdjustments(amounts = parsed)
    }

    private fun restoreDraft(): ChargeUiState? {
        if (!savedStateHandle.contains(KEY_DRAFT_INSTALLMENT)) return null
        val installment = savedStateHandle.get<Int>(KEY_DRAFT_INSTALLMENT)
            ?.takeIf { it in PaymentMath.INSTALLMENTS }
            ?: 1
        val adjustments = decodeAdjustments(
            savedStateHandle.get<ArrayList<String>>(KEY_DRAFT_ADJUSTMENTS),
        )
        return ChargeUiState(
            serviceIds = serviceIds,
            clientId = route.clientId,
            clientName = route.clientName,
            total = PaymentMath.formatMoney(total),
            installment = installment,
            installmentValues = PaymentMath.installmentValues(total, installment),
            useFreeAmount = savedStateHandle.get<Boolean>(KEY_DRAFT_USE_FREE) ?: false,
            freeAmount = savedStateHandle.get<String>(KEY_DRAFT_FREE_AMOUNT).orEmpty(),
            adjustment = savedStateHandle.get<String>(KEY_DRAFT_ADJUSTMENT).orEmpty(),
            adjustments = adjustments,
            reference = savedStateHandle.get<String>(KEY_DRAFT_REFERENCE).orEmpty(),
            totalFinal = PaymentMath.formatMoney(total),
            note = savedStateHandle.get<String>(KEY_DRAFT_NOTE).orEmpty(),
            selectedMethodId = savedStateHandle.get<Int>(KEY_DRAFT_METHOD_ID),
            errorRes = if (serviceIds.isEmpty()) R.string.payment_error_no_services else null,
        )
    }

    private fun decodeAdjustments(raw: ArrayList<String>?): List<ChargeAdjustmentInput> =
        raw.orEmpty().mapIndexed { index, encoded ->
            val parts = encoded.split(SEPARATOR, limit = 2)
            ChargeAdjustmentInput(
                key = index,
                description = parts.getOrElse(0) { "" },
                amount = parts.getOrElse(1) { "" },
            )
        }

    private fun persistDraft() {
        val current = _state.value
        savedStateHandle[KEY_DRAFT_INSTALLMENT] = current.installment
        savedStateHandle[KEY_DRAFT_USE_FREE] = current.useFreeAmount
        savedStateHandle[KEY_DRAFT_FREE_AMOUNT] = current.freeAmount
        savedStateHandle[KEY_DRAFT_ADJUSTMENT] = current.adjustment
        savedStateHandle[KEY_DRAFT_ADJUSTMENTS] = ArrayList(
            current.adjustments.map { "${it.description}$SEPARATOR${it.amount}" },
        )
        savedStateHandle[KEY_DRAFT_REFERENCE] = current.reference
        savedStateHandle[KEY_DRAFT_NOTE] = current.note
        savedStateHandle[KEY_DRAFT_METHOD_ID] = current.selectedMethodId
    }

    private fun clearDraft() {
        listOf(
            KEY_DRAFT_INSTALLMENT,
            KEY_DRAFT_USE_FREE,
            KEY_DRAFT_FREE_AMOUNT,
            KEY_DRAFT_ADJUSTMENT,
            KEY_DRAFT_ADJUSTMENTS,
            KEY_DRAFT_REFERENCE,
            KEY_DRAFT_NOTE,
            KEY_DRAFT_METHOD_ID,
        ).forEach { savedStateHandle.remove<Any>(it) }
    }

    private sealed interface ParsedAdjustment {
        data object Blank : ParsedAdjustment
        data object Invalid : ParsedAdjustment
        data class Value(val amount: BigDecimal) : ParsedAdjustment
    }

    private data class ParsedGranularAdjustments(
        val amounts: List<Pair<String, BigDecimal>> = emptyList(),
        val errorRes: Int? = null,
    )

    private companion object {
        const val KEY_DRAFT_INSTALLMENT = "draft_charge_installment"
        const val KEY_DRAFT_USE_FREE = "draft_charge_use_free"
        const val KEY_DRAFT_FREE_AMOUNT = "draft_charge_free_amount"
        const val KEY_DRAFT_ADJUSTMENT = "draft_charge_adjustment"
        const val KEY_DRAFT_ADJUSTMENTS = "draft_charge_adjustments"
        const val KEY_DRAFT_REFERENCE = "draft_charge_reference"
        const val KEY_DRAFT_NOTE = "draft_charge_note"
        const val KEY_DRAFT_METHOD_ID = "draft_charge_method_id"
        const val SEPARATOR = "\u001F"
    }
}
