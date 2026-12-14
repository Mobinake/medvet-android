package com.medvet.android.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.medvet.android.R
import com.medvet.android.data.local.UnpaidServiceEntity
import com.medvet.android.data.repository.PaymentMath
import com.medvet.android.data.repository.PaymentRepository
import com.medvet.android.feature.shell.PaymentsRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.format.DateTimeParseException
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UnpaidUiState(
    val dateFrom: String = LocalDate.now().minusDays(30).toString(),
    val dateTo: String = LocalDate.now().toString(),
    val clientId: Int? = null,
    val clientName: String? = null,
    val services: List<UnpaidServiceEntity> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val selectedClientId: Int? = null,
    val selectedTotal: String = "0.00",
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorRes: Int? = null,
    val selectionErrorRes: Int? = null,
) {
    val canCharge: Boolean get() = selected.isNotEmpty() && selectedClientId != null

    val selectedServices: List<UnpaidServiceEntity>
        get() = services.filter { it.serviceId in selected }
}

private data class UnpaidFilter(val dateFrom: String, val dateTo: String, val clientId: Int?)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class UnpaidViewModel @Inject constructor(
    private val repository: PaymentRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val route: PaymentsRoute = savedStateHandle.toRoute()
    private val _state = MutableStateFlow(
        UnpaidUiState(
            dateFrom = savedStateHandle[KEY_FROM] ?: LocalDate.now().minusDays(30).toString(),
            dateTo = savedStateHandle[KEY_TO] ?: LocalDate.now().toString(),
            clientId = route.clientId,
            clientName = route.clientName,
        ),
    )
    val state: StateFlow<UnpaidUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state
                .map { it.roomFilter() }
                .filterNotNull()
                .distinctUntilChanged()
                .flatMapLatest { filter ->
                    repository.observeUnpaid(filter.dateFrom, filter.dateTo, filter.clientId)
                }
                .collect { rows -> applyRows(rows) }
        }
        refresh()
    }

    fun onDateFromChange(value: String) {
        savedStateHandle[KEY_FROM] = value
        _state.update { it.copy(dateFrom = value, errorRes = null) }
    }

    fun onDateToChange(value: String) {
        savedStateHandle[KEY_TO] = value
        _state.update { it.copy(dateTo = value, errorRes = null) }
    }

    /** Valida el rango antes de consultar; las fechas viven en el SavedStateHandle. */
    fun applyFilter() {
        val current = _state.value
        if (!isIsoDate(current.dateFrom) || !isIsoDate(current.dateTo) ||
            current.dateFrom > current.dateTo
        ) {
            _state.update { it.copy(errorRes = R.string.payment_filter_invalid) }
            return
        }
        _state.update { it.copy(errorRes = null, loading = true) }
        refresh()
    }

    fun refresh() {
        val current = _state.value
        _state.update { it.copy(refreshing = true, errorRes = null) }
        viewModelScope.launch {
            repository.refreshUnpaid(current.dateFrom, current.dateTo, current.clientId)
                .onFailure { error ->
                    _state.update {
                        it.copy(refreshing = false, loading = false, errorRes = paymentErrorRes(error))
                    }
                }
                .onSuccess {
                    _state.update { it.copy(refreshing = false, loading = false, errorRes = null) }
                }
        }
    }

    /**
     * why: el servidor exige que todos los servicios del cobro sean del mismo cliente; se rechaza
     * la seleccion cruzada en cliente en vez de dejar que el 422 llegue recien al confirmar — #14
     */
    fun toggle(serviceId: Int) {
        val current = _state.value
        val row = current.services.firstOrNull { it.serviceId == serviceId } ?: return
        // why: un servicio con cobro en cuotas ya registrado lo rechaza el servidor con 409
        // PAYMENT_ALREADY_SETTLED; no se ofrece cobrarlo de nuevo — #77
        if (row.paymentId != null) return
        val owner = current.selectedClientId
        if (owner != null && owner != row.clientId && serviceId !in current.selected) {
            _state.update { it.copy(selectionErrorRes = R.string.payment_selection_other_client) }
            return
        }
        val selected = if (serviceId in current.selected) {
            current.selected - serviceId
        } else {
            current.selected + serviceId
        }
        val selectedRows = current.services.filter { it.serviceId in selected }
        _state.update {
            it.copy(
                selected = selected,
                selectedClientId = selectedRows.firstOrNull()?.clientId,
                selectedTotal = totalOf(selectedRows),
                selectionErrorRes = null,
            )
        }
    }

    fun clearSelection() {
        _state.update {
            it.copy(selected = emptySet(), selectedClientId = null, selectedTotal = "0.00", selectionErrorRes = null)
        }
    }

    /**
     * Filtro con el que se consulta Room, o `null` mientras las fechas escritas no formen un rango
     * valido.
     *
     * why: consultar en cada tecla con una fecha intermedia hacia que Room emitiera una lista
     * vacia y `applyRows` borrara la seleccion del usuario — #77
     */
    private fun UnpaidUiState.roomFilter(): UnpaidFilter? {
        if (!isIsoDate(dateFrom) || !isIsoDate(dateTo) || dateFrom > dateTo) return null
        return UnpaidFilter(dateFrom, dateTo, clientId)
    }

    private fun applyRows(rows: List<UnpaidServiceEntity>) {
        _state.update { current ->
            // why: una consulta intermedia puede volver vacia mientras se editan las fechas;
            // intersectar contra vacio borraba los checkboxes ya marcados — #77
            val selected = if (rows.isEmpty()) {
                current.selected
            } else {
                current.selected.intersect(rows.map { it.serviceId }.toSet())
            }
            val selectedRows = rows.filter { it.serviceId in selected }
            current.copy(
                services = rows,
                loading = false,
                selected = selected,
                selectedClientId = when {
                    selected.isEmpty() -> null
                    selectedRows.isEmpty() -> current.selectedClientId
                    else -> selectedRows.first().clientId
                },
                selectedTotal = when {
                    selected.isEmpty() -> "0.00"
                    selectedRows.isEmpty() -> current.selectedTotal
                    else -> totalOf(selectedRows)
                },
            )
        }
    }

    private fun totalOf(rows: List<UnpaidServiceEntity>): String =
        PaymentMath.formatMoney(rows.fold(java.math.BigDecimal.ZERO) { total, row ->
            total.add(PaymentMath.parseMoney(row.serviceCost))
        })

    private fun isIsoDate(value: String): Boolean = try {
        LocalDate.parse(value)
        true
    } catch (error: DateTimeParseException) {
        false
    }

    private companion object {
        const val KEY_FROM = "unpaid_date_from"
        const val KEY_TO = "unpaid_date_to"
    }
}
