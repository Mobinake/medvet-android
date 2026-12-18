package com.medvet.android.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.repository.EmailRepository
import com.medvet.android.domain.model.EmailLog
import com.medvet.android.ui.messageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EmailHistoryUiState(
    val items: List<EmailLog> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val statusFilter: String? = null,
    @StringRes val errorRes: Int? = null,
)

@HiltViewModel
class EmailHistoryViewModel @Inject constructor(
    private val repository: EmailRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EmailHistoryUiState())
    val state: StateFlow<EmailHistoryUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun refresh() = load()

    fun setStatusFilter(status: String?) {
        _state.update { it.copy(statusFilter = status) }
        load()
    }

    private fun load() {
        _state.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            repository.history(status = _state.value.statusFilter)
                .onSuccess { page ->
                    _state.update {
                        it.copy(
                            items = page.items,
                            total = page.total,
                            loading = false,
                            loaded = true,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(loading = false, loaded = true, errorRes = error.messageRes())
                    }
                }
        }
    }
}

internal fun emailKindLabel(kind: String): Int = when (kind) {
    EmailLog.KIND_DOCUMENT -> R.string.email_history_kind_document
    EmailLog.KIND_TEST -> R.string.email_history_kind_test
    else -> R.string.email_history_kind_notice
}

internal fun emailStatusLabel(status: String): Int =
    if (status == EmailLog.STATUS_SENT) {
        R.string.email_history_status_sent
    } else {
        R.string.email_history_status_failed
    }
