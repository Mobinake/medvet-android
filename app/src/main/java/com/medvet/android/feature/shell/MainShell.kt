package com.medvet.android.feature.shell

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.medvet.android.R
import com.medvet.android.core.notifications.LocalNotifier
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.visibleSections
import com.medvet.android.feature.agenda.AgendaScreen
import com.medvet.android.feature.agenda.AppointmentDetailScreen
import com.medvet.android.feature.agenda.AppointmentFormScreen
import com.medvet.android.feature.animals.AnimalDetailScreen
import com.medvet.android.feature.animals.AnimalFormScreen
import com.medvet.android.feature.animals.AnimalsScreen
import com.medvet.android.feature.clients.ClientDetailScreen
import com.medvet.android.feature.clients.ClientFormScreen
import com.medvet.android.feature.clients.ClientsScreen
import com.medvet.android.feature.clinical.BoostersScreen
import com.medvet.android.feature.clinical.ConsultationFormScreen
import com.medvet.android.feature.clinical.ExamFormScreen
import com.medvet.android.feature.clinical.VaccineFormScreen
import com.medvet.android.feature.dashboard.DashboardScreen
import com.medvet.android.feature.help.HelpCenterScreen
import com.medvet.android.feature.onboarding.OnboardingDialog
import com.medvet.android.feature.onboarding.OnboardingViewModel
import com.medvet.android.feature.payments.ChargeScreen
import com.medvet.android.feature.payments.PaymentDetailScreen
import com.medvet.android.feature.payments.UnpaidScreen
import com.medvet.android.feature.profile.ProfileScreen
import com.medvet.android.feature.reminders.RemindersScreen
import com.medvet.android.feature.search.SearchScreen
import com.medvet.android.feature.settings.InvoiceSeriesScreen
import com.medvet.android.feature.settings.SettingsScreen
import com.medvet.android.feature.stock.StockAlertsScreen
import com.medvet.android.feature.stock.StockCatalogScreen
import com.medvet.android.feature.stock.StockDetailScreen
import com.medvet.android.feature.stock.StockMovementScreen
import com.medvet.android.feature.stock.StockProductFormScreen
import com.medvet.android.feature.users.UsersScreen
import com.medvet.android.ui.SessionViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    user: UserAccount,
    initialDestination: String? = null,
    onDestinationConsumed: () -> Unit = {},
    sessionViewModel: SessionViewModel = hiltViewModel(),
    onboardingViewModel: OnboardingViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val sections = remember(user) { visibleSections(user) }
    val currentEntry by navController.currentBackStackEntryAsState()
    val selected = currentEntry.currentSection()
    val onboarding by onboardingViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(user.role) { onboardingViewModel.bind(user.role) }

    LaunchedEffect(initialDestination) {
        val destination = initialDestination ?: return@LaunchedEffect
        val route: Any? = when (destination) {
            LocalNotifier.DESTINATION_APPOINTMENTS -> {
                if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) AgendaRoute else null
            }

            LocalNotifier.DESTINATION_BOOSTERS -> when {
                user.canViewBoosters() -> BoostersRoute
                NavSection.REMINDERS.isVisibleFor(user) -> RemindersRoute
                else -> null
            }

            LocalNotifier.DESTINATION_SYNC -> SettingsRoute
            else -> null
        }
        if (route != null) {
            navController.navigate(route) { launchSingleTop = true }
        }
        onDestinationConsumed()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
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
                            Icon(
                                Icons.Filled.Menu,
                                contentDescription = stringResource(R.string.nav_menu),
                            )
                        }
                    },
                    actions = {
                        if (NavSection.SEARCH.isVisibleFor(user)) {
                            IconButton(
                                onClick = {
                                    navController.navigate(SearchRoute) { launchSingleTop = true }
                                },
                            ) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.nav_search),
                                )
                            }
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
                composable<HomeRoute> {
                    DashboardScreen(
                        user = user,
                        onOpenAgenda = { navController.navigate(AgendaRoute) },
                        onNewAppointment = { navController.navigate(AppointmentFormRoute()) },
                        onOpenAppointment = { localId ->
                            navController.navigate(AppointmentDetailRoute(localId))
                        },
                        onOpenHelp = { navController.navigate(HelpRoute) { launchSingleTop = true } },
                    )
                }
                composable<ClientsRoute> {
                    if (user.hasPermission(Permissions.CLIENT_VIEW)) {
                        ClientsScreen(
                            canAdd = user.hasPermission(Permissions.CLIENT_ADD),
                            canChange = user.hasPermission(Permissions.CLIENT_CHANGE),
                            onOpen = { localId -> navController.navigate(ClientDetailRoute(localId)) },
                            onNew = { navController.navigate(ClientFormRoute()) },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<ClientDetailRoute> {
                    if (user.hasPermission(Permissions.CLIENT_VIEW)) {
                        ClientDetailScreen(
                            canEdit = user.hasPermission(Permissions.CLIENT_CHANGE),
                            canAddAnimal = user.hasPermission(Permissions.ANIMAL_ADD),
                            canDelete = user.hasPermission(Permissions.CLIENT_DELETE),
                            canViewPayments = user.hasPermission(Permissions.PAYMENT_VIEW),
                            canScheduleAppointment = user.hasPermission(Permissions.APPOINTMENT_ADD),
                            onEdit = { localId -> navController.navigate(ClientFormRoute(localId)) },
                            onNewAnimal = { localId ->
                                navController.navigate(AnimalFormRoute(ownerLocalId = localId))
                            },
                            onOpenAnimal = { localId ->
                                navController.navigate(AnimalDetailRoute(localId))
                            },
                            onScheduleAppointment = { clientLocalId, animalLocalId ->
                                navController.navigate(
                                    AppointmentFormRoute(
                                        animalLocalId = animalLocalId,
                                        clientLocalId = clientLocalId,
                                    ),
                                )
                            },
                            onOpenUnpaid = { serverId, clientName ->
                                navController.navigate(PaymentsRoute(clientId = serverId, clientName = clientName))
                            },
                            onDeleted = { navController.popBackStack() },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<ClientFormRoute> {
                    if (user.hasPermission(Permissions.CLIENT_ADD) ||
                        user.hasPermission(Permissions.CLIENT_CHANGE)
                    ) {
                        ClientFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AnimalsRoute> {
                    if (user.hasPermission(Permissions.ANIMAL_VIEW)) {
                        AnimalsScreen(
                            canAdd = user.hasPermission(Permissions.ANIMAL_ADD),
                            canChange = user.hasPermission(Permissions.ANIMAL_CHANGE),
                            onOpen = { localId -> navController.navigate(AnimalDetailRoute(localId)) },
                            onNew = { navController.navigate(AnimalFormRoute()) },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AnimalDetailRoute> {
                    if (user.hasPermission(Permissions.ANIMAL_VIEW)) {
                        AnimalDetailScreen(
                            canEdit = user.hasPermission(Permissions.ANIMAL_CHANGE),
                            canAddConsultation = user.hasPermission(Permissions.CONSULTATION_ADD),
                            canAddVaccine = user.hasPermission(Permissions.VACCINE_ADD),
                            canAddExam = user.hasPermission(Permissions.EXAM_ADD),
                            canViewBoosters = user.canViewBoosters(),
                            canScheduleAppointment = user.hasPermission(Permissions.APPOINTMENT_ADD),
                            onEdit = { localId -> navController.navigate(AnimalFormRoute(localId = localId)) },
                            onScheduleAppointment = { clientLocalId, animalLocalId ->
                                navController.navigate(
                                    AppointmentFormRoute(
                                        animalLocalId = animalLocalId,
                                        clientLocalId = clientLocalId,
                                    ),
                                )
                            },
                            onClose = { navController.popBackStack() },
                            onNewConsultation = { localId ->
                                navController.navigate(ConsultationFormRoute(animalLocalId = localId))
                            },
                            onNewVaccine = { localId ->
                                navController.navigate(VaccineFormRoute(animalLocalId = localId))
                            },
                            onNewExam = { localId ->
                                navController.navigate(ExamFormRoute(animalLocalId = localId))
                            },
                            onOpenBoosters = { navController.navigate(BoostersRoute) },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<ConsultationFormRoute> {
                    if (user.hasPermission(Permissions.CONSULTATION_ADD)) {
                        ConsultationFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<VaccineFormRoute> {
                    if (user.hasPermission(Permissions.VACCINE_ADD)) {
                        VaccineFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<ExamFormRoute> {
                    if (user.hasPermission(Permissions.EXAM_ADD)) {
                        ExamFormScreen(
                            canQuickCreateName = user.canQuickCreateExamName(),
                            onDone = { navController.popBackStack() },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<BoostersRoute> {
                    if (user.hasPermission(Permissions.VACCINE_VIEW)) {
                        BoostersScreen(
                            canAddVaccine = user.hasPermission(Permissions.VACCINE_ADD),
                            onApplyVaccine = { animalLocalId ->
                                navController.navigate(VaccineFormRoute(animalLocalId = animalLocalId))
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AnimalFormRoute> {
                    if (user.hasPermission(Permissions.ANIMAL_ADD) ||
                        user.hasPermission(Permissions.ANIMAL_CHANGE)
                    ) {
                        AnimalFormScreen(
                            canDelete = user.hasPermission(Permissions.ANIMAL_DELETE),
                            onClose = { navController.popBackStack() },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AgendaRoute> {
                    if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) {
                        AgendaScreen(
                            canAdd = user.hasPermission(Permissions.APPOINTMENT_ADD),
                            canChange = user.hasPermission(Permissions.APPOINTMENT_CHANGE),
                            onOpen = { localId ->
                                navController.navigate(AppointmentDetailRoute(localId))
                            },
                            onNew = { date -> navController.navigate(AppointmentFormRoute(date = date)) },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AppointmentDetailRoute> {
                    if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) {
                        AppointmentDetailScreen(
                            canEdit = user.hasPermission(Permissions.APPOINTMENT_CHANGE),
                            canDelete = user.hasPermission(Permissions.APPOINTMENT_DELETE),
                            canAttend = user.hasPermission(Permissions.CONSULTATION_ADD),
                            canOpenAnimal = user.hasPermission(Permissions.ANIMAL_VIEW),
                            onEdit = { localId ->
                                navController.navigate(AppointmentFormRoute(localId = localId))
                            },
                            onDeleted = { navController.popBackStack() },
                            onOpenAnimal = { animalLocalId ->
                                navController.navigate(AnimalDetailRoute(animalLocalId))
                            },
                            onAttend = { animalLocalId, appointmentLocalId ->
                                navController.navigate(
                                    ConsultationFormRoute(
                                        animalLocalId = animalLocalId,
                                        appointmentLocalId = appointmentLocalId,
                                    ),
                                )
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<AppointmentFormRoute> {
                    if (user.hasPermission(Permissions.APPOINTMENT_ADD) ||
                        user.hasPermission(Permissions.APPOINTMENT_CHANGE)
                    ) {
                        AppointmentFormScreen(
                            onDone = { navController.popBackStack() },
                            onNewAnimal = if (user.hasPermission(Permissions.ANIMAL_ADD)) {
                                { navController.navigate(AnimalFormRoute()) }
                            } else {
                                null
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<SearchRoute> {
                    if (NavSection.SEARCH.isVisibleFor(user)) {
                        SearchScreen(
                            onOpenClient = { localId ->
                                navController.navigate(ClientDetailRoute(localId))
                            },
                            onOpenAnimal = { localId ->
                                navController.navigate(AnimalDetailRoute(localId))
                            },
                            onOpenAppointment = { localId ->
                                navController.navigate(AppointmentDetailRoute(localId))
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<RemindersRoute> {
                    if (NavSection.REMINDERS.isVisibleFor(user)) {
                        RemindersScreen(
                            canEditClients = user.hasPermission(Permissions.CLIENT_CHANGE),
                            onEditClient = { serverId ->
                                navController.navigate(ClientFormRoute(serverId = serverId))
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<PaymentsRoute> {
                    if (user.hasPermission(Permissions.PAYMENT_VIEW)) {
                        UnpaidScreen(
                            canCharge = user.hasPermission(Permissions.PAYMENT_ADD),
                            onCharge = { serviceIds, total, clientId, clientName ->
                                navController.navigate(
                                    ChargeRoute(
                                        serviceIds = serviceIds,
                                        total = total,
                                        clientId = clientId,
                                        clientName = clientName,
                                    ),
                                )
                            },
                            onOpenPayment = { paymentId ->
                                navController.navigate(PaymentDetailRoute(paymentId))
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<ChargeRoute> {
                    if (user.hasPermission(Permissions.PAYMENT_ADD)) {
                        ChargeScreen(
                            canAddMethod = user.hasPermission(Permissions.PAYMENT_METHOD_ADD),
                            canCharge = user.hasPermission(Permissions.PAYMENT_ADD),
                            onClose = { navController.popBackStack() },
                            onOpenPayment = { paymentId ->
                                navController.navigate(PaymentDetailRoute(paymentId)) {
                                    popUpTo<PaymentsRoute> { inclusive = false }
                                }
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<PaymentDetailRoute> {
                    if (user.hasPermission(Permissions.PAYMENT_VIEW)) {
                        PaymentDetailScreen(canChange = user.hasPermission(Permissions.PAYMENT_CHANGE))
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<InvoiceSeriesRoute> {
                    if (user.hasPermission(Permissions.INVOICE_SERIE_VIEW)) {
                        InvoiceSeriesScreen(
                            canAdd = user.hasPermission(Permissions.INVOICE_SERIE_ADD),
                            canChange = user.hasPermission(Permissions.INVOICE_SERIE_CHANGE),
                            canDelete = user.hasPermission(Permissions.INVOICE_SERIE_DELETE),
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<StockRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_VIEW)) {
                        StockCatalogScreen(
                            canAdd = user.hasPermission(Permissions.INVENTORY_ADD),
                            onOpenProduct = { productId ->
                                navController.navigate(StockDetailRoute(productId))
                            },
                            onNewProduct = { navController.navigate(StockProductFormRoute()) },
                            onOpenAlerts = { navController.navigate(StockAlertsRoute) },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<StockDetailRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_VIEW)) {
                        StockDetailScreen(
                            canChange = user.hasPermission(Permissions.INVENTORY_CHANGE),
                            canMove = user.hasPermission(Permissions.INVENTORY_MOVEMENT_ADD),
                            onEdit = { productId ->
                                navController.navigate(StockProductFormRoute(productId = productId))
                            },
                            onNewMovement = { productId ->
                                navController.navigate(StockMovementRoute(productId = productId))
                            },
                            onDeactivated = { navController.popBackStack() },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<StockProductFormRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_ADD) ||
                        user.hasPermission(Permissions.INVENTORY_CHANGE)
                    ) {
                        StockProductFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<StockMovementRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_MOVEMENT_ADD)) {
                        StockMovementScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<StockAlertsRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_VIEW)) {
                        StockAlertsScreen(
                            canMove = user.hasPermission(Permissions.INVENTORY_MOVEMENT_ADD),
                            onOpenProduct = { productId ->
                                navController.navigate(StockDetailRoute(productId))
                            },
                            onNewEntry = { productId ->
                                navController.navigate(
                                    StockMovementRoute(productId = productId, movementType = "entry"),
                                )
                            },
                        )
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<UsersRoute> {
                    if (user.hasPermission(Permissions.USER_VIEW)) {
                        UsersScreen(user = user)
                    } else {
                        ForbiddenScreen()
                    }
                }
                composable<SettingsRoute> {
                    SettingsScreen(
                        user = user,
                        onOpenInvoiceSeries = { navController.navigate(InvoiceSeriesRoute) },
                        onRestartOnboarding = onboardingViewModel::restart,
                        onOpenHelp = { navController.navigate(HelpRoute) { launchSingleTop = true } },
                    )
                }
                composable<HelpRoute> {
                    HelpCenterScreen(
                        user = user,
                        onRestartOnboarding = onboardingViewModel::restart,
                    )
                }
                composable<ProfileRoute> {
                    ProfileScreen(
                        user = user,
                        onLogout = { sessionViewModel.logout() },
                    )
                }
            }
        }
    }

    if (onboarding.visible) {
        OnboardingDialog(user = user, onDismiss = onboardingViewModel::dismiss)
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

private fun NavBackStackEntry?.currentSection(): NavSection {
    val entry = this ?: return NavSection.HOME
    return when {
        entry.destination.hasRoute<HomeRoute>() -> NavSection.HOME
        entry.destination.hasRoute<ClientsRoute>() ||
            entry.destination.hasRoute<ClientDetailRoute>() ||
            entry.destination.hasRoute<ClientFormRoute>() -> NavSection.CLIENTS
        entry.destination.hasRoute<AnimalsRoute>() ||
            entry.destination.hasRoute<AnimalFormRoute>() ||
            entry.destination.hasRoute<AnimalDetailRoute>() ||
            entry.destination.hasRoute<ConsultationFormRoute>() ||
            entry.destination.hasRoute<VaccineFormRoute>() ||
            entry.destination.hasRoute<ExamFormRoute>() ||
            entry.destination.hasRoute<BoostersRoute>() -> NavSection.ANIMALS
        entry.destination.hasRoute<AgendaRoute>() ||
            entry.destination.hasRoute<AppointmentDetailRoute>() ||
            entry.destination.hasRoute<AppointmentFormRoute>() -> NavSection.AGENDA
        entry.destination.hasRoute<UsersRoute>() -> NavSection.USERS
        entry.destination.hasRoute<SearchRoute>() -> NavSection.SEARCH
        entry.destination.hasRoute<RemindersRoute>() -> NavSection.REMINDERS
        entry.destination.hasRoute<PaymentsRoute>() ||
            entry.destination.hasRoute<ChargeRoute>() ||
            entry.destination.hasRoute<PaymentDetailRoute>() -> NavSection.PAYMENTS
        entry.destination.hasRoute<StockRoute>() ||
            entry.destination.hasRoute<StockDetailRoute>() ||
            entry.destination.hasRoute<StockProductFormRoute>() ||
            entry.destination.hasRoute<StockMovementRoute>() ||
            entry.destination.hasRoute<StockAlertsRoute>() -> NavSection.STOCK
        entry.destination.hasRoute<SettingsRoute>() ||
            entry.destination.hasRoute<InvoiceSeriesRoute>() -> NavSection.SETTINGS
        entry.destination.hasRoute<HelpRoute>() -> NavSection.HELP
        else -> NavSection.PROFILE
    }
}

private fun NavSection.route(): Any = when (this) {
    NavSection.HOME -> HomeRoute
    NavSection.CLIENTS -> ClientsRoute
    NavSection.ANIMALS -> AnimalsRoute
    NavSection.AGENDA -> AgendaRoute
    NavSection.SEARCH -> SearchRoute
    NavSection.REMINDERS -> RemindersRoute
    NavSection.PAYMENTS -> PaymentsRoute()
    NavSection.STOCK -> StockRoute
    NavSection.USERS -> UsersRoute
    NavSection.SETTINGS -> SettingsRoute
    NavSection.HELP -> HelpRoute
    NavSection.PROFILE -> ProfileRoute
}
