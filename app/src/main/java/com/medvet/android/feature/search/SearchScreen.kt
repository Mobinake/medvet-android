package com.medvet.android.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medvet.android.R
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    onOpenClient: (String) -> Unit,
    onOpenAnimal: (String) -> Unit,
    onOpenAppointment: (String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val unavailable = stringResource(R.string.search_result_unavailable)

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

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
                label = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
            if (state.searching) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.offline) {
                Text(
                    text = stringResource(R.string.search_offline_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            state.errorRes?.let { message ->
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = viewModel::retry) {
                    Text(stringResource(R.string.retry))
                }
            }
            if (state.hits.isEmpty() && state.query.isNotBlank() && !state.searching) {
                Text(stringResource(R.string.search_empty))
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = state.hits,
                    key = { hit -> "${hit.kind.name}:${hit.localId ?: hit.serverId}:${hit.label}" },
                ) { hit ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    val target = viewModel.resolve(hit)
                                    if (target == null) {
                                        snackbar.showSnackbar(unavailable)
                                    } else {
                                        when (target.kind) {
                                            SearchKind.CLIENT -> onOpenClient(target.localId)
                                            SearchKind.ANIMAL -> onOpenAnimal(target.localId)
                                            SearchKind.APPOINTMENT -> onOpenAppointment(target.localId)
                                        }
                                    }
                                }
                            },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(hit.label, style = MaterialTheme.typography.titleMedium)
                            Text(hit.subtitle, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = stringResource(hit.kind.labelRes()),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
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

private fun SearchKind.labelRes(): Int = when (this) {
    SearchKind.CLIENT -> R.string.search_kind_client
    SearchKind.ANIMAL -> R.string.search_kind_animal
    SearchKind.APPOINTMENT -> R.string.search_kind_appointment
}
