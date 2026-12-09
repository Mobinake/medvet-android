package com.medvet.android.feature.settings

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.messageRes

@Composable
fun SettingsScreen(
    user: UserAccount,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity

    LaunchedEffect(state.serverUrlSaved, state.clinicSaved, state.passwordSaved) {
        if (state.serverUrlSaved || state.clinicSaved || state.passwordSaved) {
            viewModel.consumeFlags()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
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
            error = state.passwordError?.messageRes(),
            saved = state.passwordSaved,
            onSave = viewModel::changePassword,
        )

        if (user.hasPermission(Permissions.CONFIG_CLINIC_CHANGE)) {
            HorizontalDivider()
            ClinicSection(
                state = state,
                onSave = viewModel::saveClinic,
            )
        }
    }
}

@Composable
private fun LanguageSection(activity: Activity?) {
    val context = LocalContext.current
    var language by remember { mutableStateOf(LanguageStore.read(context)) }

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
    var value by remember(url) { mutableStateOf(url) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(stringResource(R.string.settings_server)) },
            singleLine = true,
            isError = invalid,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onSave(value) }) {
            Text(stringResource(R.string.settings_server_save))
        }
    }
}

@Composable
private fun PasswordSection(error: Int?, saved: Boolean, onSave: (String, String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }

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
            Text(text = stringResource(error), color = MaterialTheme.colorScheme.error)
        }
        if (saved) {
            Text(text = stringResource(R.string.settings_password_updated))
        }
        Button(
            onClick = {
                onSave(current, newPassword)
                current = ""
                newPassword = ""
            },
            enabled = current.isNotBlank() && newPassword.length >= 8,
        ) {
            Text(stringResource(R.string.settings_save))
        }
    }
}

@Composable
private fun ClinicSection(state: SettingsUiState, onSave: (String, String, String) -> Unit) {
    val config = state.clinic
    var currency by remember(config) { mutableStateOf(config?.currencySymbol.orEmpty()) }
    var pagination by remember(config) { mutableStateOf(config?.pagination?.toString().orEmpty()) }
    var footer by remember(config) { mutableStateOf(config?.documentFooter.orEmpty()) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = stringResource(R.string.settings_clinic), style = MaterialTheme.typography.titleMedium)
        if (config == null) {
            Text(text = stringResource(R.string.home_placeholder))
        } else {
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
            state.clinicError?.let {
                Text(text = stringResource(it.messageRes()), color = MaterialTheme.colorScheme.error)
            }
            if (state.clinicSaved) {
                Text(text = stringResource(R.string.settings_saved))
            }
            Button(onClick = { onSave(currency, pagination, footer) }) {
                Text(stringResource(R.string.settings_save))
            }
        }
    }
}
