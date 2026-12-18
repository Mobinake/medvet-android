package com.medvet.android.feature.settings

import android.app.Activity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.BuildConfig
import com.medvet.android.R
import com.medvet.android.core.platform.LanguageStore
import com.medvet.android.domain.model.ClinicProfile
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.messageText
import kotlinx.coroutines.delay

/** Tiempo que el aviso de guardado queda visible antes de consumirse. */
internal const val SETTINGS_SAVED_CONFIRMATION_VISIBLE_MS = 3_000L

/** Espera el tiempo visible del aviso y recien despues limpia los flags de guardado. */
internal suspend fun awaitSavedConfirmationVisible(
    visibleMillis: Long = SETTINGS_SAVED_CONFIRMATION_VISIBLE_MS,
    consume: () -> Unit,
) {
    delay(visibleMillis)
    consume()
}

@Composable
fun SettingsScreen(
    user: UserAccount,
    onOpenInvoiceSeries: () -> Unit,
    onRestartOnboarding: () -> Unit,
    onOpenHelp: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity

    LaunchedEffect(state.serverUrlSaved, state.clinicSaved, state.passwordSaved) {
        if (state.serverUrlSaved || state.clinicSaved || state.passwordSaved) {
            awaitSavedConfirmationVisible { viewModel.consumeFlags() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LanguageSection(activity)
        HorizontalDivider()

        if (BuildConfig.DEBUG) {
            ServerUrlSection(
                url = state.serverUrl,
                invalid = state.serverUrlInvalid,
                onSave = viewModel::saveServerUrl,
            )
            HorizontalDivider()
        }

        PasswordSection(
            error = state.passwordError,
            saved = state.passwordSaved,
            saveEvent = state.passwordSaveEvent,
            onSave = viewModel::changePassword,
        )

        HorizontalDivider()
        SettingsToolsSection(
            canExportClients = user.hasPermission(Permissions.CLIENT_VIEW),
            canExportProducts = user.hasPermission(Permissions.INVENTORY_VIEW),
        )

        if (user.hasPermission(Permissions.CONFIG_CLINIC_CHANGE)) {
            HorizontalDivider()
            ClinicSection(
                state = state,
                onSave = viewModel::saveClinic,
            )
        }

        // why: las series de facturacion se gestionan solo desde Ajustes y solo con permiso
        // invoicing.*; no se agrega Facturacion al menu principal — #14
        if (user.hasPermission(Permissions.INVOICE_SERIE_VIEW)) {
            HorizontalDivider()
            InvoiceSeriesSection(onOpen = onOpenInvoiceSeries)
        }

        HorizontalDivider()
        OnboardingSection(onRestart = onRestartOnboarding)

        HorizontalDivider()
        HelpSection(onOpen = onOpenHelp)
    }
}

@Composable
private fun HelpSection(onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_help),
            style = MaterialTheme.typography.titleMedium,
        )
        Button(onClick = onOpen) {
            Text(stringResource(R.string.help_open))
        }
    }
}

@Composable
private fun OnboardingSection(onRestart: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_onboarding),
            style = MaterialTheme.typography.titleMedium,
        )
        Button(onClick = onRestart) {
            Text(stringResource(R.string.onboarding_restart))
        }
    }
}

@Composable
private fun InvoiceSeriesSection(onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_invoicing_series),
            style = MaterialTheme.typography.titleMedium,
        )
        Button(onClick = onOpen) {
            Text(stringResource(R.string.invoicing_series_title))
        }
    }
}

@Composable
private fun LanguageSection(activity: Activity?) {
    val context = LocalContext.current
    var language by rememberSaveable { mutableStateOf(LanguageStore.read(context)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = stringResource(R.string.settings_language), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LanguageStore.supported.forEach { tag ->
                FilterChip(
                    selected = language == tag,
                    onClick = {
                        if (language != tag) {
                            language = tag
                            LanguageStore.write(context, tag)
                            activity?.recreate()
                        }
                    },
                    label = { Text(tag) },
                )
            }
        }
    }
}

@Composable
private fun ServerUrlSection(url: String, invalid: Boolean, onSave: (String) -> Unit) {
    var value by rememberSaveable(url) { mutableStateOf(url) }
    var confirmChange by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(stringResource(R.string.settings_server)) },
            singleLine = true,
            isError = invalid,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                if (value.trim() == url.trim()) onSave(value) else confirmChange = true
            },
        ) {
            Text(stringResource(R.string.settings_server_save))
        }
    }

    if (confirmChange) {
        AlertDialog(
            onDismissRequest = { confirmChange = false },
            title = { Text(stringResource(R.string.settings_server_confirm_title)) },
            text = { Text(stringResource(R.string.settings_server_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmChange = false
                        onSave(value)
                    },
                ) {
                    Text(stringResource(R.string.settings_server_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmChange = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun PasswordSection(
    error: com.medvet.android.core.network.ApiFailure?,
    saved: Boolean,
    saveEvent: Int,
    onSave: (String, String) -> Unit,
) {
    var current by rememberSaveable { mutableStateOf("") }
    var newPassword by rememberSaveable { mutableStateOf("") }

    // Los campos se limpian solo después de que la API confirmó el cambio.
    LaunchedEffect(saveEvent) {
        if (saveEvent > 0) {
            current = ""
            newPassword = ""
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = stringResource(R.string.settings_password), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = current,
            onValueChange = { current = it },
            label = { Text(stringResource(R.string.settings_current_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = newPassword,
            onValueChange = { newPassword = it },
            label = { Text(stringResource(R.string.settings_new_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) {
            Text(text = error.messageText(), color = MaterialTheme.colorScheme.error)
        }
        if (saved) {
            Text(text = stringResource(R.string.settings_password_updated))
        }
        Button(
            onClick = { onSave(current, newPassword) },
            enabled = current.isNotBlank() && newPassword.length >= 8,
        ) {
            Text(stringResource(R.string.settings_save))
        }
    }
}

@Composable
private fun ClinicSection(
    state: SettingsUiState,
    onSave: (String, String, String, ClinicProfile) -> Unit,
) {
    val config = state.clinic
    if (config != null) {
        val profile = config.profile
        var currency by rememberSaveable(config) { mutableStateOf(config.currencySymbol) }
        var pagination by rememberSaveable(config) { mutableStateOf(config.pagination.toString()) }
        var footer by rememberSaveable(config) { mutableStateOf(config.documentFooter) }
        var commercialName by rememberSaveable(config) { mutableStateOf(profile.commercialName) }
        var legalName by rememberSaveable(config) { mutableStateOf(profile.legalName) }
        var taxId by rememberSaveable(config) { mutableStateOf(profile.taxId) }
        var address by rememberSaveable(config) { mutableStateOf(profile.address) }
        var phone by rememberSaveable(config) { mutableStateOf(profile.phone) }
        var whatsApp by rememberSaveable(config) { mutableStateOf(profile.whatsApp) }
        var contactEmail by rememberSaveable(config) { mutableStateOf(profile.contactEmail) }
        var bankName by rememberSaveable(config) { mutableStateOf(profile.bankName) }
        var bankAccountName by rememberSaveable(config) { mutableStateOf(profile.bankAccountName) }
        var bankAccountNumber by rememberSaveable(config) { mutableStateOf(profile.bankAccountNumber) }
        var bankIban by rememberSaveable(config) { mutableStateOf(profile.bankIban) }
        var bankAlias by rememberSaveable(config) { mutableStateOf(profile.bankAlias) }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = stringResource(R.string.settings_clinic), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = currency,
                onValueChange = { currency = it },
                label = { Text(stringResource(R.string.settings_currency)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pagination,
                onValueChange = { pagination = it },
                label = { Text(stringResource(R.string.settings_pagination)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = footer,
                onValueChange = { footer = it },
                label = { Text(stringResource(R.string.settings_footer)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.settings_clinic_profile),
                style = MaterialTheme.typography.titleSmall,
            )
            ClinicField(commercialName, { commercialName = it }, R.string.settings_commercial_name)
            ClinicField(legalName, { legalName = it }, R.string.settings_legal_name)
            ClinicField(taxId, { taxId = it }, R.string.settings_tax_id)
            ClinicField(address, { address = it }, R.string.settings_address)
            ClinicField(phone, { phone = it }, R.string.settings_phone)
            ClinicField(whatsApp, { whatsApp = it }, R.string.settings_whatsapp)
            ClinicField(contactEmail, { contactEmail = it }, R.string.settings_contact_email)
            Text(
                text = stringResource(R.string.settings_bank_details),
                style = MaterialTheme.typography.titleSmall,
            )
            ClinicField(bankName, { bankName = it }, R.string.settings_bank_name)
            ClinicField(bankAccountName, { bankAccountName = it }, R.string.settings_bank_account_name)
            ClinicField(
                bankAccountNumber,
                { bankAccountNumber = it },
                R.string.settings_bank_account_number,
            )
            ClinicField(bankIban, { bankIban = it }, R.string.settings_bank_iban)
            ClinicField(bankAlias, { bankAlias = it }, R.string.settings_bank_alias)
            state.clinicError?.let {
                Text(text = it.messageText(), color = MaterialTheme.colorScheme.error)
            }
            if (state.clinicSaved) {
                Text(text = stringResource(R.string.settings_saved))
            }
            Button(
                onClick = {
                    onSave(
                        currency,
                        pagination,
                        footer,
                        ClinicProfile(
                            commercialName = commercialName,
                            legalName = legalName,
                            taxId = taxId,
                            address = address,
                            phone = phone,
                            whatsApp = whatsApp,
                            contactEmail = contactEmail,
                            bankName = bankName,
                            bankAccountName = bankAccountName,
                            bankAccountNumber = bankAccountNumber,
                            bankIban = bankIban,
                            bankAlias = bankAlias,
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.settings_save))
            }
        }
    }
}

@Composable
private fun ClinicField(
    value: String,
    onChange: (String) -> Unit,
    @StringRes labelRes: Int,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
