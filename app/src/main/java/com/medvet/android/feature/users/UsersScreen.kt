package com.medvet.android.feature.users

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import com.medvet.android.ui.label
import com.medvet.android.ui.messageText

@Composable
fun UsersScreen(
    user: UserAccount,
    viewModel: UsersViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editorId by rememberSaveable { mutableStateOf<Int?>(null) }
    var passwordId by rememberSaveable { mutableStateOf<Int?>(null) }
    val newUserDescription = stringResource(R.string.fab_new_user)
    val editorTarget = state.items.firstOrNull { it.id == editorId }
    val passwordTarget = state.items.firstOrNull { it.id == passwordId }

    val canChange = user.hasPermission(Permissions.USER_CHANGE)
    val canAdd = user.hasPermission(Permissions.USER_ADD)
    val errorText = state.error?.messageText()

    LaunchedEffect(state.saved) {
        if (state.saved) viewModel.consumeSaved()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text(stringResource(R.string.users_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FilterChip(
                selected = state.includeInactive,
                onClick = { viewModel.onIncludeInactiveChange(!state.includeInactive) },
                label = { Text(stringResource(R.string.users_include_inactive)) },
            )
            if (editorId == null && passwordId == null) {
                errorText?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
            }

            if (state.items.isEmpty() && !state.loading) {
                Text(text = stringResource(R.string.users_empty))
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.items, key = { it.id }) { item ->
                    UserCard(
                        user = item,
                        canChange = canChange,
                        onEdit = { editorId = item.id },
                        onToggleActive = {
                            if (item.isActive) viewModel.deactivate(item.id) else viewModel.activate(item.id)
                        },
                        onResetPassword = { passwordId = item.id },
                    )
                }
            }
        }
        if (canAdd) {
            FloatingActionButton(
                onClick = { editorId = -1 },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { Icon(Icons.Default.Add, contentDescription = newUserDescription) }
        }
    }

    if (editorId != null) {
        UserEditorDialog(
            existing = editorTarget,
            isAdmin = user.role == UserRole.ADMIN,
            errorText = errorText,
            onDismiss = { editorId = null },
            onSubmit = { username, password, email, fullName, role ->
                val onResult: (Boolean) -> Unit = { accepted -> if (accepted) editorId = null }
                val target = editorTarget
                if (target == null) {
                    viewModel.createUser(username, password, email, fullName, role, onResult)
                } else {
                    viewModel.updateUser(target.id, email, fullName, role, onResult)
                }
            },
        )
    }

    if (passwordId != null) {
        val targetId = passwordId
        PasswordDialog(
            errorText = errorText,
            onDismiss = { passwordId = null },
            onSubmit = { newPassword ->
                if (targetId != null) {
                    viewModel.resetPassword(targetId, newPassword) { accepted ->
                        if (accepted) passwordId = null
                    }
                }
            },
        )
    }
}

@Composable
private fun UserCard(
    user: UserAccount,
    canChange: Boolean,
    onEdit: () -> Unit,
    onToggleActive: () -> Unit,
    onResetPassword: () -> Unit,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = user.fullName.ifBlank { user.username },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(text = "@${user.username}", style = MaterialTheme.typography.bodySmall)
                Text(
                    text = "${user.role.label()} · " + stringResource(
                        if (user.isActive) R.string.users_active else R.string.users_inactive,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (canChange) {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.users_more_actions),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.users_edit)) },
                        onClick = { menuOpen = false; onEdit() },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (user.isActive) R.string.users_deactivate else R.string.users_activate,
                                ),
                            )
                        },
                        onClick = { menuOpen = false; onToggleActive() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.users_reset_password)) },
                        onClick = { menuOpen = false; onResetPassword() },
                    )
                }
            }
        }
    }
}

@Composable
private fun UserEditorDialog(
    existing: UserAccount?,
    isAdmin: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onSubmit: (username: String, password: String, email: String?, fullName: String, role: String) -> Unit,
) {
    var username by rememberSaveable { mutableStateOf(existing?.username.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf(existing?.email.orEmpty()) }
    var fullName by rememberSaveable { mutableStateOf(existing?.fullName.orEmpty()) }
    var role by rememberSaveable { mutableStateOf(existing?.role?.wire ?: UserRole.RECEPCION.wire) }

    val roles = listOfNotNull(
        if (isAdmin) UserRole.ADMIN else null,
        UserRole.ADMINISTRACION,
        UserRole.VETERINARIO,
        UserRole.RECEPCION,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (existing == null) R.string.users_new else R.string.users_edit))
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
            ) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(R.string.login_username)) },
                    singleLine = true,
                    enabled = existing == null,
                )
                if (existing == null) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.login_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text(stringResource(R.string.field_full_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.field_email)) },
                    singleLine = true,
                )
                errorText?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    roles.forEach { option ->
                        FilterChip(
                            selected = role == option.wire,
                            onClick = { role = option.wire },
                            label = { Text(option.label()) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(username, password, email.ifBlank { null }, fullName, role) },
                enabled = username.isNotBlank() && (existing != null || password.length >= 8),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun PasswordDialog(
    errorText: String?,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var password by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.users_reset_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.settings_new_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                )
                errorText?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(password) }, enabled = password.length >= 8) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
