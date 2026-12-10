package com.medvet.android.feature.reminders

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.ui.messageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemindersUiState(
    val boosterDays: String = "0",
    val unpaidDays: String = "30",
    val bundle: RemindersBundle = RemindersBundle(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val invalidDays: Boolean = false,
    @StringRes val errorRes: Int? = null,
)

@HiltViewModel
class RemindersViewModel @Inject constructor(
    private val api: MedVetApi,
) : ViewModel() {
    private val _state = MutableStateFlow(RemindersUiState())
    val state: StateFlow<RemindersUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun onBoosterDaysChange(value: String) {
        _state.update { it.copy(boosterDays = digits(value), invalidDays = false) }
    }

    fun onUnpaidDaysChange(value: String) {
        _state.update { it.copy(unpaidDays = digits(value), invalidDays = false) }
    }

    fun apply() {
        load()
    }

    private fun load() {
        val booster = parseDays(_state.value.boosterDays)
        val unpaid = parseDays(_state.value.unpaidDays)
        if (booster == null || unpaid == null) {
            _state.update { it.copy(invalidDays = true, errorRes = null, loading = false) }
            return
        }
        _state.update { it.copy(loading = true, invalidDays = false, errorRes = null) }
        viewModelScope.launch {
            runCatching { api.whatsappReminders(booster, unpaid) }.fold(
                onSuccess = { dto ->
                    _state.update {
                        it.copy(
                            bundle = RemindersBundle.from(dto),
                            loading = false,
                            loaded = true,
                        )
                    }
                },
                onFailure = { error ->
                    _state.update { it.copy(loading = false, errorRes = error.messageRes()) }
                },
            )
        }
    }

    private fun digits(value: String): String = value.filter { it.isDigit() }.take(MAX_DAYS_DIGITS)

    private companion object {
        const val MAX_DAYS_DIGITS = 4
    }
}
