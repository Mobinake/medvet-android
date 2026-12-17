package com.medvet.android.feature.clinical

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.medvet.android.R
import com.medvet.android.data.repository.AnimalRepository
import com.medvet.android.data.repository.ClientRepository
import com.medvet.android.data.repository.ClinicalRepository
import com.medvet.android.ui.openExternalUri
import com.medvet.android.ui.whatsAppUri
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal val BOOSTER_WINDOWS = listOf(7, 15, 30)
private const val DEFAULT_BOOSTER_WINDOW = 30

data class BoosterRow(
    val vaccineLocalId: String,
    val animalLocalId: String,
    val animalName: String,
    val vaccineTypeName: String,
    val booster: String,
    val daysLeft: Long,
    val ownerPhone: String = "",
)

data class BoosterGroups(
    val overdue: List<BoosterRow>,
    val upcoming: List<BoosterRow>,
)

/** Separa vencidos (< 0) de próximos (>= 0) dentro de la ventana elegida y ordena por urgencia. */
internal fun groupBoosters(rows: List<BoosterRow>, windowDays: Int): BoosterGroups {
    val inWindow = rows.filter { it.daysLeft <= windowDays }
    return BoosterGroups(
        overdue = inWindow.filter { it.daysLeft < 0 }.sortedBy { it.daysLeft },
        upcoming = inWindow.filter { it.daysLeft >= 0 }.sortedBy { it.daysLeft },
    )
}

data class BoostersUiState(
    val windowDays: Int = DEFAULT_BOOSTER_WINDOW,
    val overdue: List<BoosterRow> = emptyList(),
    val upcoming: List<BoosterRow> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BoostersViewModel @Inject constructor(
    repository: ClinicalRepository,
    animals: AnimalRepository,
    clients: ClientRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val window = savedStateHandle.getStateFlow(KEY_WINDOW, DEFAULT_BOOSTER_WINDOW)

    private val rows = repository.observeExamBoosters().map { vaccines ->
        vaccines.mapNotNull { vaccine ->
            val date = runCatching { LocalDate.parse(vaccine.booster) }.getOrNull() ?: return@mapNotNull null
            val daysLeft = ChronoUnit.DAYS.between(LocalDate.now(), date)
            val animal = animals.get(vaccine.animalLocalId)
            val owner = animal?.ownerLocalId?.let { clients.get(it) }
            BoosterRow(
                vaccineLocalId = vaccine.localId,
                animalLocalId = vaccine.animalLocalId,
                animalName = animal?.name.orEmpty(),
                vaccineTypeName = vaccine.vaccineTypeName,
                booster = vaccine.booster.orEmpty(),
                daysLeft = daysLeft,
                ownerPhone = owner?.client?.let { it.cellphone.ifBlank { it.phone } }.orEmpty(),
            )
        }
    }

    val uiState: StateFlow<BoostersUiState> = combine(window, rows) { days, rows ->
        val groups = groupBoosters(rows, days)
        BoostersUiState(windowDays = days, overdue = groups.overdue, upcoming = groups.upcoming)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BoostersUiState())

    fun setWindow(days: Int) {
        if (days !in BOOSTER_WINDOWS) return
        savedStateHandle[KEY_WINDOW] = days
    }

    private companion object {
        const val KEY_WINDOW = "booster_days"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoostersScreen(
    canAddVaccine: Boolean,
    onApplyVaccine: (String) -> Unit,
    viewModel: BoostersViewModel = hiltViewModel(),
) {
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
        ) {
            BOOSTER_WINDOWS.forEach { days ->
                FilterChip(
                    selected = state.windowDays == days,
                    onClick = { viewModel.setWindow(days) },
                    label = { Text(stringResource(windowLabel(days))) },
                )
            }
        }
        if (state.overdue.isEmpty() && state.upcoming.isEmpty()) {
            Text(stringResource(R.string.clinical_boosters_empty), style = MaterialTheme.typography.bodySmall)
        }
        if (state.overdue.isNotEmpty()) {
            SectionTitle(stringResource(R.string.clinical_boosters_overdue_section))
            state.overdue.forEach { row ->
                BoosterCard(
                    row = row,
                    canAddVaccine = canAddVaccine,
                    onApplyVaccine = { onApplyVaccine(row.animalLocalId) },
                )
            }
        }
        if (state.upcoming.isNotEmpty()) {
            SectionTitle(stringResource(R.string.clinical_boosters_upcoming_section))
            state.upcoming.forEach { row ->
                BoosterCard(
                    row = row,
                    canAddVaccine = canAddVaccine,
                    onApplyVaccine = { onApplyVaccine(row.animalLocalId) },
                )
            }
        }
    }
}

private fun windowLabel(days: Int): Int = when (days) {
    7 -> R.string.clinical_booster_7d
    15 -> R.string.clinical_booster_15d
    else -> R.string.clinical_booster_30d
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoosterCard(
    row: BoosterRow,
    canAddVaccine: Boolean,
    onApplyVaccine: () -> Unit,
) {
    val context = LocalContext.current
    val message = stringResource(
        R.string.clinical_booster_whatsapp_message,
        row.vaccineTypeName,
        row.animalName.ifBlank { row.animalLocalId },
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(row.animalName.ifBlank { row.animalLocalId }, style = MaterialTheme.typography.titleSmall)
            Text(row.vaccineTypeName, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = dueText(row),
                style = MaterialTheme.typography.bodySmall,
                color = if (row.daysLeft < 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            if (row.ownerPhone.isBlank()) {
                Text(
                    stringResource(R.string.clinical_booster_no_phone),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val uri = whatsAppUri(row.ownerPhone)
                            ?.let { "$it?text=${Uri.encode(message)}" }
                        if (uri != null) openExternalUri(context, uri)
                    },
                    enabled = row.ownerPhone.isNotBlank(),
                ) {
                    Text(stringResource(R.string.action_whatsapp))
                }
                if (canAddVaccine) {
                    Button(onClick = onApplyVaccine) {
                        Text(stringResource(R.string.clinical_booster_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun dueText(row: BoosterRow): String {
    val days = row.daysLeft
    return when {
        days < 0 -> {
            val overdueDays = (-days).toInt()
            pluralStringResource(R.plurals.clinical_booster_overdue, overdueDays, row.booster, overdueDays)
        }
        days == 0L -> stringResource(R.string.clinical_booster_due_today, row.booster)
        else -> {
            val left = days.toInt()
            pluralStringResource(R.plurals.clinical_booster_days_left, left, row.booster, left)
        }
    }
}
