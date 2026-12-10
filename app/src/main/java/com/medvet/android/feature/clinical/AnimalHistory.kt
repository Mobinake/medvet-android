package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.local.TimelineRow
import com.medvet.android.data.repository.ClinicalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AnimalHistoryViewModel @Inject constructor(
    private val repository: ClinicalRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val timeline: StateFlow<List<TimelineRow>> = repository
        .observeTimeline(savedStateHandle["localId"] ?: "")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun retry(kind: String, localId: String) {
        viewModelScope.launch { repository.retry(kind, localId) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnimalHistorySection(
    canAddConsultation: Boolean,
    canAddVaccine: Boolean,
    canAddExam: Boolean,
    onNewConsultation: () -> Unit,
    onNewVaccine: () -> Unit,
    onNewExam: () -> Unit,
    onOpenBoosters: () -> Unit,
    viewModel: AnimalHistoryViewModel = hiltViewModel(),
) {
    val timeline by viewModel.timeline.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (canAddConsultation) {
                Button(onClick = onNewConsultation) {
                    Text(stringResource(R.string.clinical_new_consultation_short))
                }
            }
            if (canAddVaccine) {
                Button(onClick = onNewVaccine) {
                    Text(stringResource(R.string.clinical_new_vaccine_short))
                }
            }
            if (canAddExam) {
                Button(onClick = onNewExam) {
                    Text(stringResource(R.string.clinical_new_exam_short))
                }
            }
        }
        OutlinedButton(onClick = onOpenBoosters, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.clinical_boosters_title))
        }
        if (timeline.isEmpty()) {
            Text(stringResource(R.string.clinical_history_empty), style = MaterialTheme.typography.bodySmall)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            timeline.forEach { row ->
                TimelineCard(
                    row = row,
                    canRetry = true,
                    onRetry = { viewModel.retry(row.kind, row.localId) },
                )
            }
        }
    }
}
