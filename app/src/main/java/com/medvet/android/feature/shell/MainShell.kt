package com.medvet.android.feature.shell

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.medvet.android.R
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.visibleSections
import com.medvet.android.feature.home.HomeScreen
import com.medvet.android.feature.profile.ProfileScreen
import com.medvet.android.feature.settings.SettingsScreen
import com.medvet.android.feature.users.UsersScreen
import com.medvet.android.ui.SessionViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    user: UserAccount,
    sessionViewModel: SessionViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val sections = remember(user) { visibleSections(user) }
    var selected by rememberSaveable { mutableStateOf(NavSection.HOME) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    text = user.fullName.ifBlank { user.username },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(24.dp),
                )
                sections.forEach { section ->
                    NavigationDrawerItem(
                        label = { Text(stringResource(section.labelRes)) },
                        selected = section == selected,
                        onClick = {
                            selected = section
                            scope.launch { drawerState.close() }
                            navController.navigate(section.route()) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(selected.labelRes)) },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = null)
                        }
                    },
                )
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable<HomeRoute> { HomeScreen() }
                composable<UsersRoute> {
                    if (user.hasPermission(Permissions.USER_VIEW)) {
                        UsersScreen(user = user)
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<SettingsRoute> { SettingsScreen(user = user) }
                composable<ProfileRoute> {
                    ProfileScreen(
                        user = user,
                        onLogout = { sessionViewModel.logout() },
                    )
                }
            }
        }
    }
}

@Composable
private fun ForbiddenScreen() {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier.padding(24.dp),
    ) {
        Text(
            text = stringResource(R.string.error_forbidden),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

private fun NavSection.route(): Any = when (this) {
    NavSection.HOME -> HomeRoute
    NavSection.USERS -> UsersRoute
    NavSection.SETTINGS -> SettingsRoute
    NavSection.PROFILE -> ProfileRoute
}
