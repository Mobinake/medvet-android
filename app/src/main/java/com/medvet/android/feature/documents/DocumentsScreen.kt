package com.medvet.android.feature.documents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import com.medvet.android.core.documents.openDocument
import com.medvet.android.core.documents.shareDocument
import com.medvet.android.data.remote.dto.DocumentDto
import com.medvet.android.ui.Selector
import kotlinx.coroutines.launch

@Composable
fun DocumentsScreen(
    canUpload: Boolean,
    canDelete: Boolean,
    canViewTemplates: Boolean,
    onOpenTemplates: () -> Unit,
    viewModel: DocumentsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf<Int?>(null) }

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                copyPickedDocument(context, uri).fold(
                    onSuccess = viewModel::onPickedDocument,
                    onFailure = viewModel::onPickError,
                )
            }
        }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                copyPickedDocument(context, uri).fold(
                    onSuccess = viewModel::onPickedDocument,
                    onFailure = viewModel::onPickError,
                )
            }
        }
    }

    LaunchedEffect(state.fileEvent) {
        val event = state.fileEvent ?: return@LaunchedEffect
        val opened = when (event.action) {
            DocumentFileAction.VIEW -> openDocument(context, event.file, event.mimeType)
            DocumentFileAction.SHARE -> shareDocument(
                context,
                event.file,
                event.mimeType,
                subject = event.file.name,
            )
        }
        if (!opened) {
            viewModel.onFileActionFailed(event.action)
        } else {
            viewModel.consumeFileEvent()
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
            if (!state.subjectName.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.documents_filter_subject, state.subjectName.orEmpty()),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (canViewTemplates) {
                TextButton(onClick = onOpenTemplates) {
                    Text(stringResource(R.string.documents_templates_open))
                }
            }
        }
        if (canUpload) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        imageLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    enabled = !state.uploading,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.documents_new_image))
                }
                Button(
                    onClick = { pdfLauncher.launch(arrayOf("application/pdf")) },
                    enabled = !state.uploading,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.documents_new_pdf))
                }
            }
        }
        state.messageRes?.let { res ->
            Text(
                text = stringResource(res),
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
        if (state.expiringSoon.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.documents_expiring_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    state.expiringSoon.forEach { document ->
                        Text(
                            text = stringResource(
                                R.string.documents_expiring_item,
                                document.name,
                                document.expiryDate.orEmpty(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        if (state.loading) {
            Text(
                text = stringResource(R.string.documents_loading),
                style = MaterialTheme.typography.bodySmall,
            )
            CircularProgressIndicator()
        }
        if (!state.loading && state.documents.isEmpty()) {
            Text(stringResource(R.string.documents_empty))
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.documents, key = { it.id }) { document ->
                DocumentCard(
                    document = document,
                    canEdit = canUpload,
                    canDelete = canDelete,
                    busy = state.busy || state.downloadingId != null,
                    downloading = state.downloadingId == document.id,
                    onView = { viewModel.openFile(document, DocumentFileAction.VIEW) },
                    onShare = { viewModel.openFile(document, DocumentFileAction.SHARE) },
                    onEdit = { viewModel.beginEdit(document) },
                    onDelete = { deleting = document.id },
                )
            }
        }
    }

    state.uploadDraft?.let { draft ->
        UploadDocumentDialog(
            draft = draft,
            templates = state.templates,
            uploading = state.uploading,
            onNameChange = viewModel::onUploadNameChange,
            onExpiryChange = viewModel::onUploadExpiryChange,
            onTemplateChange = viewModel::onUploadTemplateChange,
            onConfirm = viewModel::confirmUpload,
            onDismiss = viewModel::cancelUpload,
        )
    }

    state.editDraft?.let { draft ->
        EditDocumentDialog(
            draft = draft,
            busy = state.busy,
            onNameChange = viewModel::onEditNameChange,
            onExpiryChange = viewModel::onEditExpiryChange,
            onConfirm = viewModel::confirmEdit,
            onDismiss = viewModel::cancelEdit,
        )
    }

    deleting?.let { id ->
        val document = state.documents.firstOrNull { it.id == id }
        if (document == null) {
            deleting = null
        } else {
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text(stringResource(R.string.documents_delete_title)) },
                text = { Text(stringResource(R.string.documents_delete_message, document.name)) },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.delete(document)
                            deleting = null
                        },
                        enabled = !state.busy,
                    ) {
                        Text(stringResource(R.string.documents_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleting = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun DocumentCard(
    document: DocumentDto,
    canEdit: Boolean,
    canDelete: Boolean,
    busy: Boolean,
    downloading: Boolean,
    onView: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = document.name, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${document.mimeType} · ${document.fileSize / 1024} KB",
                style = MaterialTheme.typography.labelSmall,
            )
            if (!document.expiryDate.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.documents_expiry_label, document.expiryDate.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (downloading) {
                CircularProgressIndicator()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onView, enabled = !busy) {
                    Text(stringResource(R.string.documents_view))
                }
                TextButton(onClick = onShare, enabled = !busy) {
                    Text(stringResource(R.string.documents_share))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canEdit) {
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

@Composable
private fun UploadDocumentDialog(
    draft: UploadDraftUi,
    templates: List<com.medvet.android.data.remote.dto.TemplateDto>,
    uploading: Boolean,
    onNameChange: (String) -> Unit,
    onExpiryChange: (String) -> Unit,
    onTemplateChange: (Int?) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val options = remember(templates) {
        listOf("" to "") + templates.map { it.id.toString() to it.name }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.documents_upload_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(draft.source.name, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.documents_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.expiryDate,
                    onValueChange = onExpiryChange,
                    label = { Text(stringResource(R.string.documents_field_expiry)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Selector(
                    label = stringResource(R.string.documents_field_template),
                    options = options.map { (key, value) ->
                        key to value.ifBlank { stringResource(R.string.documents_template_none) }
                    },
                    selectedKey = draft.templateId?.toString() ?: "",
                    onSelect = { key -> onTemplateChange(key.toIntOrNull()) },
                )
                if (uploading) {
                    Text(stringResource(R.string.documents_uploading))
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !uploading) {
                Text(stringResource(R.string.documents_upload_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !uploading) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EditDocumentDialog(
    draft: DocumentEditUi,
    busy: Boolean,
    onNameChange: (String) -> Unit,
    onExpiryChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.documents_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.documents_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.expiryDate,
                    onValueChange = onExpiryChange,
                    label = { Text(stringResource(R.string.documents_field_expiry)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) {
                    Text(stringResource(R.string.templates_saving))
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !busy) {
                Text(stringResource(R.string.templates_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
