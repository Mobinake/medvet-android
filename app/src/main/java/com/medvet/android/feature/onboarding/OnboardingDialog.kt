package com.medvet.android.feature.onboarding

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.medvet.android.R
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.labelRes
import kotlinx.coroutines.launch

internal const val ONBOARDING_PAGE_COUNT = 4

@Composable
fun OnboardingDialog(
    user: UserAccount,
    onDismiss: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { ONBOARDING_PAGE_COUNT })
    val scope = rememberCoroutineScope()
    val capabilities = remember(user) { capabilitiesFor(user) }
    val pageIndicator = stringResource(
        R.string.onboarding_page_indicator,
        pagerState.currentPage + 1,
        ONBOARDING_PAGE_COUNT,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wrapContentHeight()
                .heightIn(max = 560.dp)
                .animateContentSize(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Pets,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.onboarding_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalPager(
                    state = pagerState,
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) { page ->
                    when (page) {
                        0 -> RolePage(user, capabilities)
                        1 -> OfflinePage()
                        2 -> StatusesPage()
                        else -> ShortcutsPage()
                    }
                }
                Text(
                    text = pageIndicator,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
                PageDots(current = pagerState.currentPage)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pagerState.currentPage > 0) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.onboarding_back))
                            }
                        }
                        if (pagerState.currentPage == ONBOARDING_PAGE_COUNT - 1) {
                            Button(onClick = onDismiss) {
                                Text(stringResource(R.string.onboarding_finish))
                            }
                        } else {
                            Button(
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.onboarding_next))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageDots(current: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(ONBOARDING_PAGE_COUNT) { index ->
            val selected = index == current
            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .size(if (selected) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
            )
        }
    }
}

@Composable
private fun OnboardingPage(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
        )
        content()
    }
}

@Composable
private fun RolePage(user: UserAccount, capabilities: List<RoleCapability>) {
    val role = user.role
    val roleLabel = if (role != null) {
        stringResource(role.labelRes())
    } else {
        stringResource(R.string.onboarding_role_unknown)
    }
    OnboardingPage(stringResource(R.string.onboarding_step_role_title)) {
        Text(
            text = stringResource(R.string.onboarding_role_badge, roleLabel),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(roleSummaryRes(role)),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (capabilities.isEmpty()) {
            Text(
                text = stringResource(R.string.onboarding_role_no_permissions),
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            capabilities.forEach { capability ->
                Text(
                    text = "• ${stringResource(capability.labelRes)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun OfflinePage() {
    OnboardingPage(stringResource(R.string.onboarding_step_offline_title)) {
        Text(
            text = stringResource(R.string.onboarding_offline_title),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = stringResource(R.string.onboarding_offline_body),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.onboarding_online_title),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = stringResource(R.string.onboarding_online_body),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StatusesPage() {
    OnboardingPage(stringResource(R.string.onboarding_step_statuses_title)) {
        Text(
            text = stringResource(R.string.onboarding_statuses_appointments),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.onboarding_statuses_sync),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ShortcutsPage() {
    OnboardingPage(stringResource(R.string.onboarding_step_shortcuts_title)) {
        Text(
            text = "• ${stringResource(R.string.onboarding_shortcut_pulse)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = "• ${stringResource(R.string.onboarding_shortcut_search)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = "• ${stringResource(R.string.onboarding_shortcut_refresh)}",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
