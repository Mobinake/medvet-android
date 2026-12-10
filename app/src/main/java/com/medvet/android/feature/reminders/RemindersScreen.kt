package com.medvet.android.feature.reminders

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.ui.RefreshableContent
import kotlinx.coroutines.launch

@Composable
fun RemindersScreen(viewModel: RemindersViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val whatsappMissing = stringResource(R.string.reminders_whatsapp_missing)

    Box(modifier = Modifier.fillMaxSize()) {
        RefreshableContent(
            refreshing = state.loading,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.boosterDays,
                    onValueChange = viewModel::onBoosterDaysChange,
                    label = { Text(stringResource(R.string.reminders_booster_days)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = state.unpaidDays,
                    onValueChange = viewModel::onUnpaidDaysChange,
                    label = { Text(stringResource(R.string.reminders_unpaid_days)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = viewModel::apply,
                enabled = !state.loading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.reminders_apply))
            }
            if (state.invalidDays) {
                Text(
                    text = stringResource(R.string.reminders_invalid_days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            state.errorRes?.let { message ->
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.loading) {
                CircularProgressIndicator()
            }
            Text(
                text = stringResource(
                    R.string.reminders_summary,
                    state.bundle.boosters,
                    state.bundle.unpaid,
                    state.bundle.clients,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(
                    R.string.reminders_phone_summary,
                    state.bundle.withPhone,
                    state.bundle.withoutPhone,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider()
            if (state.loaded && state.bundle.reminders.isEmpty()) {
                Text(stringResource(R.string.reminders_empty))
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.bundle.reminders, key = { it.ownerId }) { reminder ->
                    ReminderCard(
                        reminder = reminder,
                        onOpenWhatsApp = {
                            if (!openWhatsApp(context, reminder.waUrl)) {
                                scope.launch { snackbar.showSnackbar(whatsappMissing) }
                            }
                        },
                    )
                }
            }
        }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        )
    }
}

@Composable
private fun ReminderCard(reminder: WhatsAppReminder, onOpenWhatsApp: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(reminder.ownerName, style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (reminder.hasPhone) {
                    stringResource(R.string.reminders_phone_available, reminder.phone)
                } else {
                    stringResource(R.string.reminders_phone_missing)
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (reminder.hasPhone) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
            Text(
                text = stringResource(
                    R.string.reminders_badges,
                    reminder.boosters,
                    reminder.unpaid,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            reminder.lines.forEach { line ->
                Text(text = "• $line", style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = onOpenWhatsApp,
                enabled = reminder.hasPhone,
            ) {
                Text(stringResource(R.string.reminders_open_whatsapp))
            }
        }
    }
}

private fun openWhatsApp(context: Context, url: String): Boolean {
    if (url.isBlank()) return false
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    return try {
        context.startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        false
    }
}
