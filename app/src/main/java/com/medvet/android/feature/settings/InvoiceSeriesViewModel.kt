package com.medvet.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.remote.dto.InvoiceSerieDto
import com.medvet.android.data.repository.InvoiceSerieDraft
import com.medvet.android.data.repository.InvoiceSerieRepository
import com.medvet.android.feature.payments.paymentErrorRes
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.format.DateTimeParseException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InvoiceSeriesUiState(
    val series: List<InvoiceSerieDto> = emptyList(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val errorRes: Int? = null,
    val saved: Boolean = false,
)

/**
 * Series de facturacion (timbrado) desde Ajustes. Online-only: la numeracion fiscal la asigna el
 * servidor, por eso no hay cache ni cola — #14
 */
@HiltViewModel
class InvoiceSeriesViewModel @Inject constructor(
    private val repository: InvoiceSerieRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(InvoiceSeriesUiState())
    val state: StateFlow<InvoiceSeriesUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            repository.list().fold(
                onSuccess = { series ->
                    _state.update { it.copy(series = series, loading = false) }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(loading = false, errorRes = paymentErrorRes(error))
                    }
                },
            )
        }
    }

    fun save(existingId: Int?, draft: InvoiceSerieDraft) {
        val invalid = validate(existingId, draft)
        if (invalid != null) {
            _state.update { it.copy(errorRes = invalid) }
            return
        }
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, errorRes = null, saved = false) }
        viewModelScope.launch {
            val result = if (existingId == null) {
                repository.create(draft)
            } else {
                repository.update(existingId, draft)
            }
            result.fold(
                onSuccess = {
                    _state.update { it.copy(saving = false, saved = true) }
                    load()
                },
                onFailure = { error ->
                    _state.update { it.copy(saving = false, errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    fun delete(id: Int) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, errorRes = null, saved = false) }
        viewModelScope.launch {
            repository.delete(id).fold(
                onSuccess = {
                    _state.update { it.copy(saving = false, saved = true) }
                    load()
                },
                onFailure = { error ->
                    _state.update { it.copy(saving = false, errorRes = paymentErrorRes(error)) }
                },
            )
        }
    }

    fun consumeSaved() {
        _state.update { it.copy(saved = false) }
    }

    fun clearError() {
        _state.update { it.copy(errorRes = null) }
    }

    private fun validate(existingId: Int?, draft: InvoiceSerieDraft): Int? {
        if (draft.timbrado.isBlank() || draft.serie.isBlank() || draft.name.isBlank()) {
            return R.string.invoicing_series_invalid
        }
        val from = parseDate(draft.validFrom) ?: return R.string.invoicing_series_invalid
        val until = parseDate(draft.validUntil) ?: return R.string.invoicing_series_invalid
        if (from > until) return R.string.invoicing_series_invalid
        if (draft.startNumber < 0) return R.string.invoicing_series_invalid
        // why: al editar, un currentNumber vacio viajaria como `"current_number": null`
        // (Json con explicitNulls) y el PATCH no tiene de donde inferirlo — #73
        if (existingId != null && draft.currentNumber == null) {
            return R.string.invoicing_series_current_required
        }
        if (draft.currentNumber != null && draft.currentNumber < draft.startNumber) {
            return R.string.invoicing_series_invalid
        }
        return null
    }

    private fun parseDate(value: String): LocalDate? = try {
        LocalDate.parse(value)
    } catch (error: DateTimeParseException) {
        null
    }
}

/** Un timbrado vence al terminar `validUntil`; la fecha limite sigue vigente ese dia. */
fun isInvoiceSerieExpired(validUntil: String, today: LocalDate = LocalDate.now()): Boolean = try {
    LocalDate.parse(validUntil) < today
} catch (error: DateTimeParseException) {
    false
}
