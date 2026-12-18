package com.medvet.android.feature.reminders

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.ClientDao
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.repository.ClinicConfigRepository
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

data class RemindersUiState(
    val boosterDays: String = "0",
    val unpaidDays: String = "30",
    val bundle: RemindersBundle = RemindersBundle(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val invalidDays: Boolean = false,
    val openedOwnerIds: Set<Int> = emptySet(),
    @StringRes val errorRes: Int? = null,
    val emailReadyOwnerIds: Set<Int> = emptySet(),
    val emailSendingOwnerId: Int? = null,
    val emailSentOwnerId: Int? = null,
    @StringRes val emailErrorRes: Int? = null,
)

@HiltViewModel
class RemindersViewModel @Inject constructor(
    private val api: MedVetApi,
    private val savedStateHandle: SavedStateHandle,
    private val sync: SyncTrigger,
    private val emails: EmailRepository,
    private val clients: ClientDao,
    private val clinicConfig: ClinicConfigRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(
        // why: los filtros deben sobrevivir la muerte del proceso — #49
        RemindersUiState(
            boosterDays = savedStateHandle[KEY_BOOSTER_DAYS] ?: DEFAULT_BOOSTER_DAYS,
            unpaidDays = savedStateHandle[KEY_UNPAID_DAYS] ?: DEFAULT_UNPAID_DAYS,
            openedOwnerIds = savedStateHandle.get<ArrayList<Int>>(KEY_OPENED)?.toSet().orEmpty(),
        ),
    )
    val state: StateFlow<RemindersUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun onBoosterDaysChange(value: String) {
        val days = digits(value)
        savedStateHandle[KEY_BOOSTER_DAYS] = days
        _state.update { it.copy(boosterDays = days, invalidDays = false) }
    }

    fun onUnpaidDaysChange(value: String) {
        val days = digits(value)
        savedStateHandle[KEY_UNPAID_DAYS] = days
        _state.update { it.copy(unpaidDays = days, invalidDays = false) }
    }

    fun apply() {
        load()
    }

    fun markOpened(ownerId: Int) {
        val opened = _state.value.openedOwnerIds + ownerId
        savedStateHandle[KEY_OPENED] = ArrayList(opened)
        _state.update { it.copy(openedOwnerIds = opened) }
    }

    /** Pull-to-refresh: empuja los cambios pendientes antes de recalcular los recordatorios. */
    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            sync.syncNow()
            load()
        }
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
                    val bundle = RemindersBundle.from(dto)
                    _state.update {
                        it.copy(
                            bundle = bundle,
                            loading = false,
                            loaded = true,
                        )
                    }
                    refreshEmailRecipients(bundle.reminders)
                },
                onFailure = { error ->
                    _state.update { it.copy(loading = false, errorRes = error.messageRes()) }
                },
            )
        }
    }

    private suspend fun refreshEmailRecipients(reminders: List<WhatsAppReminder>) {
        val smtpConfigured = clinicConfig.load().getOrNull()?.smtpConfigured == true
        if (!smtpConfigured) {
            _state.update { it.copy(emailReadyOwnerIds = emptySet()) }
            return
        }
        val ready = reminders.mapNotNull { reminder ->
            val email = clients.findByServerId(reminder.ownerId)?.email?.trim()
            if (email.isNullOrBlank()) null else reminder.ownerId
        }.toSet()
        _state.update { it.copy(emailReadyOwnerIds = ready) }
    }

    /** Envia el recordatorio por correo al cliente local vinculado al ownerId del recordatorio. */
    fun sendReminderEmail(reminder: WhatsAppReminder, subject: String, body: String) {
        if (_state.value.emailSendingOwnerId != null) return
        if (reminder.ownerId !in _state.value.emailReadyOwnerIds) {
            _state.update { it.copy(emailErrorRes = R.string.email_no_recipient) }
            return
        }
        _state.update {
            it.copy(
                emailSendingOwnerId = reminder.ownerId,
                emailSentOwnerId = null,
                emailErrorRes = null,
            )
        }
        viewModelScope.launch {
            val toEmail = clients.findByServerId(reminder.ownerId)?.email?.trim()
            if (toEmail.isNullOrBlank()) {
                _state.update {
                    it.copy(emailSendingOwnerId = null, emailErrorRes = R.string.email_no_recipient)
                }
                return@launch
            }
            emails.send(toEmail, subject, body, EmailLog.KIND_NOTICE).fold(
                onSuccess = { log ->
                    _state.update {
                        if (log.isSent) {
                            it.copy(emailSendingOwnerId = null, emailSentOwnerId = reminder.ownerId)
                        } else {
                            it.copy(emailSendingOwnerId = null, emailErrorRes = R.string.email_send_failed)
                        }
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(emailSendingOwnerId = null, emailErrorRes = error.messageRes())
                    }
                },
            )
        }
    }

    private fun digits(value: String): String = value.filter { it.isDigit() }.take(MAX_DAYS_DIGITS)

    private companion object {
        const val MAX_DAYS_DIGITS = 4
        const val DEFAULT_BOOSTER_DAYS = "0"
        const val DEFAULT_UNPAID_DAYS = "30"
        const val KEY_BOOSTER_DAYS = "reminders_booster_days"
        const val KEY_UNPAID_DAYS = "reminders_unpaid_days"
        const val KEY_OPENED = "reminders_opened_owner_ids"
    }
}
