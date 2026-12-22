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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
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
fun RemindersScreen(
    canEditClients: Boolean,
    onEditClient: (Int) -> Unit,
    viewModel: RemindersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val whatsappMissing = stringResource(R.string.reminders_whatsapp_missing)
    val emailSubject = stringResource(R.string.reminders_email_subject)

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
                        opened = reminder.ownerId in state.openedOwnerIds,
                        canEditClients = canEditClients,
                        canEmail = reminder.ownerId in state.emailReadyOwnerIds,
                        emailSending = state.emailSendingOwnerId == reminder.ownerId,
                        emailSent = state.emailSentOwnerId == reminder.ownerId,
                        emailErrorRes = state.emailErrorRes,
                        onSendEmail = {
                            viewModel.sendReminderEmail(
                                reminder = reminder,
                                subject = emailSubject,
                                body = reminder.message.ifBlank { reminder.lines.joinToString("\n") },
                            )
                        },
                        onOpenWhatsApp = {
                            if (openWhatsApp(context, reminder.waUrl)) {
                                viewModel.markOpened(reminder.ownerId)
                            } else {
                                scope.launch { snackbar.showSnackbar(whatsappMissing) }
                            }
                        },
                        onEditClient = { onEditClient(reminder.ownerId) },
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
private fun ReminderCard(
    reminder: WhatsAppReminder,
    opened: Boolean,
    canEditClients: Boolean,
    canEmail: Boolean,
    emailSending: Boolean,
    emailSent: Boolean,
    emailErrorRes: Int?,
    onSendEmail: () -> Unit,
    onOpenWhatsApp: () -> Unit,
    onEditClient: () -> Unit,
) {
    var previewExpanded by rememberSaveable(reminder.ownerId) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(reminder.ownerName, style = MaterialTheme.typography.titleMedium)
                if (opened) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = stringResource(R.string.reminders_opened_chip),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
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
            val boostersLabel = pluralStringResource(
                R.plurals.reminders_booster_count,
                reminder.boosters,
                reminder.boosters,
            )
            val unpaidLabel = pluralStringResource(
                R.plurals.reminders_unpaid_count,
                reminder.unpaid,
                reminder.unpaid,
            )
            Text(
                text = "$boostersLabel · $unpaidLabel",
                style = MaterialTheme.typography.bodySmall,
            )
            reminder.lines.forEach { line ->
                Text(text = "• $line", style = MaterialTheme.typography.bodySmall)
            }
            if (reminder.message.isNotBlank()) {
                TextButton(onClick = { previewExpanded = !previewExpanded }) {
                    Text(
                        stringResource(
                            if (previewExpanded) {
                                R.string.reminders_preview_hide
                            } else {
                                R.string.reminders_preview_show
                            },
                        ),
                    )
                }
                if (previewExpanded) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = reminder.message,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
            Button(
                onClick = onOpenWhatsApp,
                enabled = reminder.hasPhone,
            ) {
                Text(stringResource(R.string.reminders_open_whatsapp))
            }
            if (canEmail) {
                Button(
                    onClick = onSendEmail,
                    enabled = !emailSending,
                ) {
                    Text(
                        stringResource(
                            if (emailSending) R.string.email_sending else R.string.email_send_action,
                        ),
                    )
                }
                if (emailSent) {
                    Text(
                        stringResource(R.string.email_sent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                emailErrorRes?.let { res ->
                    Text(
                        stringResource(res),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (!reminder.hasPhone && canEditClients) {
                TextButton(onClick = onEditClient) {
                    Text(stringResource(R.string.reminders_edit_client))
                }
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
