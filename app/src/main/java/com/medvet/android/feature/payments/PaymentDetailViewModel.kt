package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.PaymentInstallmentEntity
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.local.PaymentRegisterEntity
import com.medvet.android.data.local.PaymentServiceEntity
import com.medvet.android.data.repository.PaymentInstallmentDraft
import com.medvet.android.data.repository.PaymentRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PaymentDetailUiState(
    val paymentId: Int = 0,
    val payment: PaymentRegisterEntity? = null,
    val installments: List<PaymentInstallmentEntity> = emptyList(),
    val services: List<PaymentServiceEntity> = emptyList(),
    val methods: List<PaymentMethodEntity> = emptyList(),
    val note: String = "",
    val selectedMethodId: Int? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val errorRes: Int? = null,
    val noteSaved: Boolean = false,
) {
    val registeredInstallments: Int get() = installments.size

    val remaining: Int
        get() = ((payment?.installment ?: 0) - installments.size).coerceAtLeast(0)

    val fullyPaid: Boolean get() = payment?.fullyPaid == true || remaining == 0
}

@HiltViewModel
class PaymentDetailViewModel @Inject constructor(
    private val repository: PaymentRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val paymentId: Int = savedStateHandle.get<Int>(KEY_PAYMENT_ID) ?: 0
    private val _state = MutableStateFlow(PaymentDetailUiState(paymentId = paymentId))
    val state: StateFlow<PaymentDetailUiState> = _state.asStateFlow()

    private var noteEdited = false

    init {
        viewModelScope.launch {
            repository.observePayment(paymentId).collect { payment ->
                _state.update { current ->
                    current.copy(
                        payment = payment,
                        // why: pisar la nota con cada emision perderia lo que el usuario esta
                        // escribiendo; y no pisarla nunca reenviaria una nota vieja sobre el
                        // valor refrescado del servidor — #14
                        note = if (noteEdited) current.note else payment?.note ?: current.note,
                        loading = false,
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.observeInstallments(paymentId).collect { rows ->
                _state.update { it.copy(installments = rows) }
            }
        }
        viewModelScope.launch {
            repository.observePaymentServices(paymentId).collect { rows ->
                _state.update { it.copy(services = rows) }
            }
        }
        viewModelScope.launch {
            repository.observePaymentMethods().collect { methods ->
                _state.update { current ->
                    current.copy(
                        methods = methods,
                        selectedMethodId = current.selectedMethodId ?: methods.firstOrNull()?.id,
                    )
                }
            }
        }
        refresh()
        loadMethods()
    }

    fun refresh() {
        viewModelScope.launch {
            repository.refreshPayment(paymentId).onFailure { error ->
                _state.update { it.copy(loading = false, errorRes = paymentErrorRes(error)) }
            }
        }
    }

    fun onNoteChange(value: String) {
        noteEdited = true
        _state.update { it.copy(note = value, noteSaved = false) }
    }

    fun selectMethod(id: Int) {
        _state.update { it.copy(selectedMethodId = id, errorRes = null) }
    }

    fun saveNote() {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, errorRes = null) }
        viewModelScope.launch {
            repository.updateNote(paymentId, _state.value.note).fold(
                onSuccess = {
                    noteEdited = false
                    _state.update { it.copy(saving = false, noteSaved = true) }
                },
                onFailure = { error ->
                    _state.update { it.copy(saving = false, errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    /** Registra una cuota pendiente con el medio elegido y la fecha de hoy. */
    fun registerInstallment() {
        val current = _state.value
        if (current.saving || current.remaining <= 0) return
        val methodId = current.selectedMethodId
        if (methodId == null) {
            _state.update { it.copy(errorRes = R.string.payment_error_payment_method_required) }
            return
        }
        _state.update { it.copy(saving = true, errorRes = null) }
        viewModelScope.launch {
            repository.addInstallments(
                paymentId,
                listOf(PaymentInstallmentDraft(methodId, LocalDate.now().toString())),
            ).fold(
                onSuccess = { _state.update { it.copy(saving = false) } },
                onFailure = { error ->
                    _state.update { it.copy(saving = false, errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    fun consumeNoteSaved() {
        _state.update { it.copy(noteSaved = false) }
    }

    private fun loadMethods() {
        viewModelScope.launch {
            repository.refreshPaymentMethods().onFailure { error ->
                _state.update { it.copy(errorRes = paymentErrorRes(error)) }
            }
        }
    }

    private companion object {
        const val KEY_PAYMENT_ID = "payment_id"
    }
}
