package com.medvet.android.feature.finance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.data.remote.dto.FinanceMonthDto
import com.medvet.android.data.remote.dto.FinanceSummaryDto
import com.medvet.android.data.repository.CsvExportRepository
import com.medvet.android.data.repository.FinanceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Reportes CSV que acepta `GET /api/v1/finance/csv/{report}/{year}` (contrato 2.15). */
enum class FinanceReport(val wire: String) {
    INCOME("income"),
    PAYMENT_METHODS("payment-methods"),
    DEBTORS("debtors"),
}

data class FinanceUiState(
    val year: Int,
    val month: Int,
    val months: List<FinanceMonthDto> = emptyList(),
    val summary: FinanceSummaryDto? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val errorRes: Int? = null,
    val exporting: Boolean = false,
    val exported: File? = null,
    val exportErrorRes: Int? = null,
) {
    val canPreviousYear: Boolean get() = year > MIN_FINANCE_YEAR
    val canNextYear: Boolean get() = year < MAX_FINANCE_YEAR
    val canPreviousMonth: Boolean get() = month > 1
    val canNextMonth: Boolean get() = month < 12
}

/**
 * Estado de la pantalla "Actividad y Finanzas Anuales".
 *
 * why: los agregados se calculan en el servidor (online-only) y el año/mes iniciales salen del
 * reloj inyectado, no de `LocalDate.now()` fijo, para poder testear con un instante fijo — #145
 */
@HiltViewModel
class FinanceViewModel @Inject constructor(
    private val repository: FinanceRepository,
    private val exports: CsvExportRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val _state = MutableStateFlow(
        FinanceUiState(year = today.year, month = today.monthValue),
    )
    val state: StateFlow<FinanceUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var summaryJob: Job? = null

    init {
        reload()
    }

    fun previousYear() = selectYear(_state.value.year - 1)

    fun nextYear() = selectYear(_state.value.year + 1)

    fun previousMonth() = selectMonth(_state.value.month - 1)

    fun nextMonth() = selectMonth(_state.value.month + 1)

    fun selectYear(year: Int) {
        if (year !in MIN_FINANCE_YEAR..MAX_FINANCE_YEAR) return
        if (year == _state.value.year) return
        _state.update {
            it.copy(year = year, months = emptyList(), summary = null, loading = true, errorRes = null)
        }
        reload()
    }

    fun selectMonth(month: Int) {
        if (month !in 1..12) return
        if (month == _state.value.month) return
        _state.update { it.copy(month = month, errorRes = null) }
        loadSummary()
    }

    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true, errorRes = null) }
        reload()
    }

    fun export(report: FinanceReport) {
        if (_state.value.exporting) return
        val year = _state.value.year
        _state.update { it.copy(exporting = true, exported = null, exportErrorRes = null) }
        viewModelScope.launch {
            exports.exportFinance(report.wire, year).fold(
                onSuccess = { file -> _state.update { it.copy(exporting = false, exported = file) } },
                onFailure = { error ->
                    _state.update {
                        it.copy(exporting = false, exportErrorRes = financeErrorRes(error))
                    }
                },
            )
        }
    }

    fun consumeExport() {
        _state.update { it.copy(exported = null) }
    }

    private fun reload() {
        loadJob?.cancel()
        summaryJob?.cancel()
        val year = _state.value.year
        val month = _state.value.month
        loadJob = viewModelScope.launch {
            val activity = repository.activity(year)
            val summary = repository.summary(year, month)
            _state.update { current ->
                val failure = activity.exceptionOrNull() ?: summary.exceptionOrNull()
                current.copy(
                    months = activity.getOrNull()?.months ?: current.months,
                    summary = summary.getOrNull() ?: current.summary,
                    loading = false,
                    refreshing = false,
                    errorRes = failure?.let(::financeErrorRes),
                )
            }
        }
    }

    private fun loadSummary() {
        summaryJob?.cancel()
        val year = _state.value.year
        val month = _state.value.month
        summaryJob = viewModelScope.launch {
            repository.summary(year, month).fold(
                onSuccess = { dto ->
                    _state.update { current ->
                        if (current.year == year && current.month == month) {
                            current.copy(summary = dto, errorRes = null)
                        } else {
                            current
                        }
                    }
                },
                onFailure = { error ->
                    _state.update { current ->
                        if (current.year == year && current.month == month) {
                            current.copy(errorRes = financeErrorRes(error))
                        } else {
                            current
                        }
                    }
                },
            )
        }
    }
}
