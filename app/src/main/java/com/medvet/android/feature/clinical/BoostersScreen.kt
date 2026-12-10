package com.medvet.android.feature.clinical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.ClinicalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class BoosterRow(
    val vaccineLocalId: String,
    val animalLocalId: String,
    val animalName: String,
    val vaccineTypeName: String,
    val booster: String,
    val daysLeft: Long,
)

data class BoostersUiState(
    val days: Int = 30,
    val overdue: Boolean = true,
    val rows: List<BoosterRow> = emptyList(),
    val error: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BoostersViewModel @Inject constructor(
    repository: ClinicalRepository,
    animals: AnimalRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val days = savedStateHandle.getStateFlow(KEY_DAYS, 30)
    private val overdue = savedStateHandle.getStateFlow(KEY_OVERDUE, true)
    private val error = MutableStateFlow<String?>(null)

    private val rows = repository.observeExamBoosters().map { vaccines ->
        vaccines.mapNotNull { vaccine ->
            val date = runCatching { LocalDate.parse(vaccine.booster) }.getOrNull() ?: return@mapNotNull null
            val daysLeft = ChronoUnit.DAYS.between(LocalDate.now(), date)
            val animal = animals.get(vaccine.animalLocalId)
            BoosterRow(
                vaccineLocalId = vaccine.localId,
                animalLocalId = vaccine.animalLocalId,
                animalName = animal?.name.orEmpty(),
                vaccineTypeName = vaccine.vaccineTypeName,
                booster = vaccine.booster.orEmpty(),
                daysLeft = daysLeft,
            )
        }
    }

    val uiState: StateFlow<BoostersUiState> = combine(days, overdue, rows, error) { days, overdue, rows, error ->
        val filtered = rows.filter { row ->
            row.daysLeft <= days && (overdue || row.daysLeft >= 0)
        }.sortedBy { it.daysLeft }
        BoostersUiState(days = days, overdue = overdue, rows = filtered, error = error)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BoostersUiState())

    fun setDays(value: String) {
        val parsed = value.toIntOrNull()
        if (parsed == null || parsed !in 0..3650) {
            error.value = "Ingresá un número de días entre 0 y 3650."
            return
        }
        error.value = null
        savedStateHandle[KEY_DAYS] = parsed
    }

    fun setOverdue(value: Boolean) {
        savedStateHandle[KEY_OVERDUE] = value
    }

    private companion object {
        const val KEY_DAYS = "booster_days"
        const val KEY_OVERDUE = "booster_overdue"
    }
}

@Composable
fun BoostersScreen(viewModel: BoostersViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.clinical_boosters_title), style = MaterialTheme.typography.titleLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.days.toString(),
                onValueChange = viewModel::setDays,
                label = { Text(stringResource(R.string.clinical_boosters_days)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Text(stringResource(R.string.clinical_boosters_overdue))
            Switch(checked = state.overdue, onCheckedChange = viewModel::setOverdue)
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.rows.isEmpty()) {
            Text(stringResource(R.string.clinical_boosters_empty), style = MaterialTheme.typography.bodySmall)
        }
        state.rows.forEach { row ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(row.animalName.ifBlank { row.animalLocalId }, style = MaterialTheme.typography.titleSmall)
                    Text(row.vaccineTypeName, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (row.daysLeft < 0) {
                            stringResource(R.string.clinical_booster_overdue, row.booster, -row.daysLeft)
                        } else {
                            stringResource(R.string.clinical_booster_days_left, row.booster, row.daysLeft)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.daysLeft < 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}
