package com.medvet.android.feature.help

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.medvet.android.R
import com.medvet.android.domain.model.UserAccount

@Composable
fun HelpCenterScreen(
    user: UserAccount,
    onRestartOnboarding: () -> Unit,
) {
    val topics = remember(user) { helpTopicsFor(user) }
    val appointments = remember { appointmentGlossary() }
    val syncStatuses = remember { syncGlossary() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.help_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        CollapsibleSection(
            titleRes = R.string.help_section_guide,
            initiallyExpanded = true,
        ) {
            Text(
                text = stringResource(roleGuideIntroRes(user.role)),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (topics.isEmpty()) {
                Text(
                    text = stringResource(R.string.help_guide_no_modules),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            topics.forEach { topic ->
                Text(
                    text = stringResource(topic.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(topic.bodyRes),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        CollapsibleSection(titleRes = R.string.help_section_glossary) {
            Text(
                text = stringResource(R.string.help_glossary_appointments_title),
                style = MaterialTheme.typography.titleSmall,
            )
            appointments.forEach { entry -> GlossaryRow(entry) }
            Text(
                text = stringResource(R.string.help_glossary_sync_title),
                style = MaterialTheme.typography.titleSmall,
            )
            syncStatuses.forEach { entry -> GlossaryRow(entry) }
        }
        CollapsibleSection(titleRes = R.string.help_section_faq) {
            helpFaqEntries.forEach { entry ->
                CollapsibleFaqItem(
                    questionRes = entry.questionRes,
                    answerRes = entry.answerRes,
                )
            }
        }
        CollapsibleSection(
            titleRes = R.string.help_section_tutorial,
            initiallyExpanded = true,
        ) {
            Text(
                text = stringResource(R.string.help_tutorial_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onRestartOnboarding) {
                Text(stringResource(R.string.onboarding_restart))
            }
        }
    }
}

@Composable
private fun CollapsibleSection(
    @StringRes titleRes: Int,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) {
                        Icons.Filled.KeyboardArrowUp
                    } else {
                        Icons.Filled.KeyboardArrowDown
                    },
                    contentDescription = stringResource(
                        if (expanded) R.string.help_collapse else R.string.help_expand,
                    ),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun CollapsibleFaqItem(
    @StringRes questionRes: Int,
    @StringRes answerRes: Int,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { expanded = !expanded },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(questionRes),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = stringResource(
                    if (expanded) R.string.help_collapse else R.string.help_expand,
                ),
            )
        }
        if (expanded) {
            Text(
                text = stringResource(answerRes),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun GlossaryRow(entry: HelpGlossaryEntry) {
    val label = stringResource(entry.labelRes)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Text(
            text = stringResource(entry.descriptionRes),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
}
