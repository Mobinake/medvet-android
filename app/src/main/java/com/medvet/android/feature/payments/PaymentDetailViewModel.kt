package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.medvet.android.R
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.local.PaymentInstallmentEntity
import com.medvet.android.data.local.PaymentMethodEntity
import com.medvet.android.data.local.PaymentRegisterEntity
import com.medvet.android.data.local.PaymentServiceEntity
import com.medvet.android.data.repository.ClinicConfigRepository
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.data.repository.PaymentInstallmentDraft
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.domain.model.EmailLog
import com.medvet.android.feature.shell.PaymentDetailRoute
import com.medvet.android.ui.messageRes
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
    val emailReady: Boolean = false,
    val emailSending: Boolean = false,
    val emailSent: Boolean = false,
    val emailErrorRes: Int? = null,
) {
    val registeredInstallments: Int get() = installments.size

    val remaining: Int
        get() = ((payment?.installment ?: 0) - installments.size).coerceAtLeast(0)

    val fullyPaid: Boolean get() = payment?.fullyPaid == true || remaining == 0
}

@HiltViewModel
class PaymentDetailViewModel @Inject constructor(
    private val repository: PaymentRepository,
    private val savedStateHandle: SavedStateHandle,
    private val emails: EmailRepository,
    private val clients: ClientDao,
    private val clinicConfig: ClinicConfigRepository,
) : ViewModel() {
    private val paymentId: Int = savedStateHandle.toRoute<PaymentDetailRoute>().paymentId
    private val restoredNote: String? = savedStateHandle.get(KEY_DRAFT_NOTE)
    private val restoredMethodId: Int? = savedStateHandle.get(KEY_DRAFT_METHOD_ID)
    private val _state = MutableStateFlow(
        PaymentDetailUiState(
            paymentId = paymentId,
            note = restoredNote.orEmpty(),
            selectedMethodId = restoredMethodId,
        ),
    )
    val state: StateFlow<PaymentDetailUiState> = _state.asStateFlow()

    private var noteEdited = restoredNote != null

    /** Sube con cada edicion de la nota; el save exitoso solo limpia el borrador si no cambio. */
    private var noteRevision = 0L

    /** El primer `refreshPayment` ya termino, con exito o con error. */
    private var refreshFinished = false

    private var recipientEmail: String? = null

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
                        // why: Room emite null mientras el primer refresh de red sigue en vuelo;
                        // apagar `loading` ahi mostraba "no encontrado" durante la carga — #77
                        loading = current.loading && payment == null && !refreshFinished,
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
        loadEmailAvailability()
    }

    private fun loadEmailAvailability() {
        viewModelScope.launch {
            val smtpConfigured = clinicConfig.load().getOrNull()?.smtpConfigured == true
            repository.observePayment(paymentId).collect { payment ->
                val clientId = payment?.clientId
                val email = if (smtpConfigured && clientId != null) {
                    clients.findByServerId(clientId)?.email?.trim()?.ifBlank { null }
                } else {
                    null
                }
                recipientEmail = email
                _state.update { it.copy(emailReady = email != null) }
            }
        }
    }

    /** Envia el comprobante como texto; la pantalla arma asunto y cuerpo localizados. */
    fun sendReceiptByEmail(subject: String, body: String) {
        if (_state.value.emailSending) return
        val toEmail = recipientEmail
        if (toEmail.isNullOrBlank()) {
            _state.update { it.copy(emailErrorRes = R.string.email_no_recipient) }
            return
        }
        _state.update { it.copy(emailSending = true, emailSent = false, emailErrorRes = null) }
        viewModelScope.launch {
            emails.send(toEmail, subject, body, EmailLog.KIND_NOTICE).fold(
                onSuccess = { log ->
                    _state.update {
                        if (log.isSent) {
                            it.copy(emailSending = false, emailSent = true)
                        } else {
                            it.copy(emailSending = false, emailErrorRes = R.string.email_send_failed)
                        }
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(emailSending = false, emailErrorRes = error.messageRes())
                    }
                },
            )
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val result = repository.refreshPayment(paymentId)
            // why: con la red cerrada el detalle tiene que salir de `loading` aunque no haya
            // pago cacheado; sin esto la pantalla quedaba cargando para siempre — #77
            refreshFinished = true
            result.fold(
                onSuccess = { _state.update { it.copy(loading = false) } },
                onFailure = { error ->
                    _state.update { it.copy(loading = false, errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    fun onNoteChange(value: String) {
        noteEdited = true
        noteRevision += 1
        savedStateHandle[KEY_DRAFT_NOTE] = value
        _state.update { it.copy(note = value, noteSaved = false) }
    }

    fun selectMethod(id: Int) {
        savedStateHandle[KEY_DRAFT_METHOD_ID] = id
        _state.update { it.copy(selectedMethodId = id, errorRes = null) }
    }

    fun saveNote() {
        if (_state.value.saving) return
        // why: la revision se captura al enviar junto con el texto; si el usuario sigue editando
        // mientras el save esta en vuelo, la respuesta corresponde a un borrador viejo — #14
        val submittedRevision = noteRevision
        val submittedNote = _state.value.note
        _state.update { it.copy(saving = true, errorRes = null) }
        viewModelScope.launch {
            repository.updateNote(paymentId, submittedNote).fold(
                onSuccess = {
                    if (noteRevision == submittedRevision) {
                        noteEdited = false
                        savedStateHandle.remove<String>(KEY_DRAFT_NOTE)
                        _state.update { it.copy(saving = false, noteSaved = true) }
                    } else {
                        // why: hubo edicion durante el save; se mantiene dirty para que una
                        // emision posterior no pise lo que el usuario acaba de escribir — #14
                        _state.update { it.copy(saving = false) }
                    }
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
        const val KEY_DRAFT_NOTE = "draft_payment_detail_note"
        const val KEY_DRAFT_METHOD_ID = "draft_payment_detail_method_id"
    }
}
