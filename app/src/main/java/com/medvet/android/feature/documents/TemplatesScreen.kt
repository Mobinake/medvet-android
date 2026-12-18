package com.medvet.android.feature.documents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.data.remote.dto.TemplateDto
import com.medvet.android.data.repository.TEMPLATE_KIND_FILE_DESCRIPTOR
import com.medvet.android.data.repository.TEMPLATE_KIND_TEXT
import com.medvet.android.data.repository.TemplateDraft
import kotlinx.coroutines.delay

private const val CONFIRMATION_VISIBLE_MS = 2_000L

@Composable
fun TemplatesScreen(
    canAdd: Boolean,
    canChange: Boolean,
    canDelete: Boolean,
    viewModel: TemplatesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var renderingId by rememberSaveable { mutableStateOf<Int?>(null) }

    var editorName by rememberSaveable { mutableStateOf("") }
    var editorDescription by rememberSaveable { mutableStateOf("") }
    var editorKind by rememberSaveable { mutableStateOf(TEMPLATE_KIND_TEXT) }
    var editorText by rememberSaveable { mutableStateOf("") }
    var editorRequired by rememberSaveable { mutableStateOf(false) }
    var editorHasExpiry by rememberSaveable { mutableStateOf(false) }

    var renderAnimalId by rememberSaveable { mutableStateOf("") }
    var renderClientId by rememberSaveable { mutableStateOf("") }

    fun openEditor(template: TemplateDto?) {
        editorName = template?.name.orEmpty()
        editorDescription = template?.description.orEmpty()
        editorKind = template?.kind ?: TEMPLATE_KIND_TEXT
        editorText = template?.text.orEmpty()
        editorRequired = template?.required ?: false
        editorHasExpiry = template?.hasExpiryDate ?: false
        editingId = template?.id
        creating = template == null
    }

    LaunchedEffect(state.saved) {
        if (state.saved) {
            creating = false
            editingId = null
            delay(CONFIRMATION_VISIBLE_MS)
            viewModel.consumeSaved()
        }
    }
    LaunchedEffect(state.deleted) {
        if (state.deleted) {
            delay(CONFIRMATION_VISIBLE_MS)
            viewModel.consumeDeleted()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.templates_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (canAdd) {
                Button(onClick = { openEditor(null) }) {
                    Text(stringResource(R.string.templates_new))
                }
            }
        }
        if (state.saved) {
            Text(
                text = stringResource(R.string.templates_saved),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.deleted) {
            Text(
                text = stringResource(R.string.templates_deleted),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        state.errorRes?.let { res ->
            Text(
                text = stringResource(res),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.loading) {
            Text(
                text = stringResource(R.string.documents_loading),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!state.loading && state.templates.isEmpty()) {
            Text(stringResource(R.string.templates_empty))
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.templates, key = { it.id }) { template ->
                TemplateCard(
                    template = template,
                    canChange = canChange,
                    canDelete = canDelete,
                    busy = state.saving,
                    onRender = {
                        viewModel.clearRender()
                        renderAnimalId = ""
                        renderClientId = ""
                        renderingId = template.id
                    },
                    onEdit = { openEditor(template) },
                    onDelete = { deletingId = template.id },
                )
            }
        }
    }

    if (creating || editingId != null) {
        AlertDialog(
            onDismissRequest = {
                if (!state.saving) {
                    creating = false
                    editingId = null
                }
            },
            title = {
                Text(
                    stringResource(
                        if (editingId == null) R.string.templates_new_title else R.string.templates_edit,
                    ),
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = editorName,
                        onValueChange = { editorName = it },
                        label = { Text(stringResource(R.string.templates_field_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editorDescription,
                        onValueChange = { editorDescription = it },
                        label = { Text(stringResource(R.string.templates_field_description)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = editorKind == TEMPLATE_KIND_TEXT,
                            onClick = { editorKind = TEMPLATE_KIND_TEXT },
                            label = { Text(stringResource(R.string.templates_kind_text)) },
                        )
                        FilterChip(
                            selected = editorKind == TEMPLATE_KIND_FILE_DESCRIPTOR,
                            onClick = { editorKind = TEMPLATE_KIND_FILE_DESCRIPTOR },
                            label = { Text(stringResource(R.string.templates_kind_file)) },
                        )
                    }
                    if (editorKind == TEMPLATE_KIND_TEXT) {
                        OutlinedTextField(
                            value = editorText,
                            onValueChange = { editorText = it },
                            label = { Text(stringResource(R.string.templates_field_text)) },
                            minLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.templates_placeholders_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        FilterChip(
                            selected = editorRequired,
                            onClick = { editorRequired = !editorRequired },
                            label = { Text(stringResource(R.string.templates_required_label)) },
                        )
                        FilterChip(
                            selected = editorHasExpiry,
                            onClick = { editorHasExpiry = !editorHasExpiry },
                            label = { Text(stringResource(R.string.templates_has_expiry_label)) },
                        )
                    }
                    if (state.saving) {
                        Text(stringResource(R.string.templates_saving))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.save(
                            existingId = editingId,
                            draft = TemplateDraft(
                                name = editorName,
                                description = editorDescription,
                                kind = editorKind,
                                text = if (editorKind == TEMPLATE_KIND_TEXT) editorText else null,
                                required = editorKind == TEMPLATE_KIND_FILE_DESCRIPTOR && editorRequired,
                                hasExpiryDate = editorKind == TEMPLATE_KIND_FILE_DESCRIPTOR && editorHasExpiry,
                            ),
                        )
                    },
                    enabled = !state.saving,
                ) {
                    Text(stringResource(R.string.templates_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        creating = false
                        editingId = null
                    },
                    enabled = !state.saving,
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    renderingId?.let { templateId ->
        AlertDialog(
            onDismissRequest = {
                renderingId = null
                viewModel.clearRender()
            },
            title = { Text(stringResource(R.string.templates_render_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = renderAnimalId,
                        onValueChange = { renderAnimalId = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.templates_render_animal_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = renderClientId,
                        onValueChange = { renderClientId = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.templates_render_client_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.renderErrorRes?.let { res ->
                        Text(
                            text = stringResource(res),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    state.render?.let { render ->
                        Text(
                            text = stringResource(R.string.templates_render_rendered),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(text = render.rendered, style = MaterialTheme.typography.bodyMedium)
                        if (render.unresolved.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.templates_render_unresolved,
                                    render.unresolved.joinToString(", "),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.render(templateId, renderAnimalId, renderClientId) },
                    enabled = !state.rendering,
                ) {
                    Text(stringResource(R.string.templates_render_button))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        renderingId = null
                        viewModel.clearRender()
                    },
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    deletingId?.let { id ->
        val template = state.templates.firstOrNull { it.id == id }
        if (template == null) {
            deletingId = null
        } else {
            AlertDialog(
                onDismissRequest = { deletingId = null },
                title = { Text(stringResource(R.string.templates_delete_title)) },
                text = { Text(stringResource(R.string.templates_delete_message, template.name)) },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.delete(template.id)
                            deletingId = null
                        },
                        enabled = !state.saving,
                    ) {
                        Text(stringResource(R.string.documents_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingId = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun TemplateCard(
    template: TemplateDto,
    canChange: Boolean,
    canDelete: Boolean,
    busy: Boolean,
    onRender: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = template.name, style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(
                    if (template.kind == TEMPLATE_KIND_TEXT) {
                        R.string.templates_kind_text
                    } else {
                        R.string.templates_kind_file
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (!template.description.isNullOrBlank()) {
                Text(
                    text = template.description.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (template.kind == TEMPLATE_KIND_FILE_DESCRIPTOR) {
                if (template.required) {
                    Text(
                        text = stringResource(R.string.templates_required),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (template.hasExpiryDate) {
                    Text(
                        text = stringResource(R.string.templates_has_expiry),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (!template.text.isNullOrBlank()) {
                Text(
                    text = template.text.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (template.kind == TEMPLATE_KIND_TEXT) {
                    TextButton(onClick = onRender, enabled = !busy) {
                        Text(stringResource(R.string.templates_render))
                    }
                }
                if (canChange) {
                    TextButton(onClick = onEdit, enabled = !busy) {
                        Text(stringResource(R.string.documents_edit))
                    }
                }
                if (canDelete) {
                    TextButton(onClick = onDelete, enabled = !busy) {
                        Text(stringResource(R.string.documents_delete))
                    }
                }
            }
        }
    }
}
