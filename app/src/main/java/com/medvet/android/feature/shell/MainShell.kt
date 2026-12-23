package com.medvet.android.feature.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.medvet.android.R
import com.medvet.android.core.notifications.LocalNotifier
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.navigation.NavSection
import com.medvet.android.domain.navigation.bottomSections
import com.medvet.android.domain.navigation.groupedSections
import com.medvet.android.domain.navigation.initialSection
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
import com.medvet.android.feature.dashboard.DashboardTodoTarget
import com.medvet.android.feature.dashboard.dashboardTodoTarget
import com.medvet.android.feature.documents.DocumentsScreen
import com.medvet.android.feature.documents.TemplatesScreen
import com.medvet.android.feature.finance.FinanceScreen
import com.medvet.android.feature.help.HelpCenterScreen
import com.medvet.android.feature.onboarding.OnboardingDialog
import com.medvet.android.feature.onboarding.OnboardingViewModel
import com.medvet.android.feature.payments.ChargeScreen
import com.medvet.android.feature.payments.PaymentDetailScreen
import com.medvet.android.feature.payments.UnpaidScreen
import com.medvet.android.feature.profile.ProfileScreen
import com.medvet.android.feature.reminders.RemindersScreen
import com.medvet.android.feature.search.SearchScreen
import com.medvet.android.feature.settings.EmailHistoryScreen
import com.medvet.android.feature.settings.InvoiceSeriesScreen
import com.medvet.android.feature.settings.SettingsScreen
import com.medvet.android.feature.stock.StockAlertsScreen
import com.medvet.android.feature.stock.StockCatalogScreen
import com.medvet.android.feature.stock.StockDetailScreen
import com.medvet.android.feature.stock.StockMovementScreen
import com.medvet.android.feature.stock.StockProductFormScreen
import com.medvet.android.feature.sync.SyncStatusIndicator
import com.medvet.android.feature.sync.SyncStatusSheet
import com.medvet.android.feature.sync.SyncStatusViewModel
import com.medvet.android.feature.users.UsersScreen
import com.medvet.android.ui.LocalSnackbarHostState
import com.medvet.android.ui.SessionViewModel
import com.medvet.android.ui.label
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    user: UserAccount,
    initialDestination: String? = null,
    onDestinationConsumed: () -> Unit = {},
    sessionViewModel: SessionViewModel = hiltViewModel(),
    onboardingViewModel: OnboardingViewModel = hiltViewModel(),
    syncStatusViewModel: SyncStatusViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clientDeletedMessage = stringResource(R.string.client_deleted_snackbar)
    val appointmentDeletedMessage = stringResource(R.string.appointment_deleted_snackbar)
    val groups = remember(user) { groupedSections(user) }
    val bottom = remember(user) { bottomSections(user) }
    val currentEntry by navController.currentBackStackEntryAsState()
    val selected = currentEntry.currentSection()
    val bottomSelected = selectedBottomSection(selected, bottom)
    val showBottomBar = currentEntry.isTopLevelDestination() && bottom.isNotEmpty()
    val onboarding by onboardingViewModel.state.collectAsStateWithLifecycle()
    val syncState by syncStatusViewModel.uiState.collectAsStateWithLifecycle()
    var showSyncSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(user.role) { onboardingViewModel.bind(user.role) }

    LaunchedEffect(initialDestination, currentEntry != null) {
        val destination = initialDestination ?: return@LaunchedEffect
        if (currentEntry == null) return@LaunchedEffect
        val route: Any? = when (destination) {
            LocalNotifier.DESTINATION_APPOINTMENTS -> {
                if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) AgendaRoute() else null
            }

            LocalNotifier.DESTINATION_BOOSTERS -> when {
                user.canViewBoosters() -> BoostersRoute
                NavSection.REMINDERS.isVisibleFor(user) -> RemindersRoute
                else -> null
            }

            LocalNotifier.DESTINATION_SYNC -> SettingsRoute

            LocalNotifier.DESTINATION_DOCUMENTS -> {
                if (NavSection.DOCUMENTS.isVisibleFor(user)) DocumentsRoute() else null
            }

            else -> null
        }
        if (route != null) {
            navController.navigate(route) { launchSingleTop = true }
        }
        onDestinationConsumed()
    }

    val goBack: () -> Unit = {
        if (!navController.popBackStack()) {
            navController.navigate(initialSection(user).route()) { launchSingleTop = true }
        }
    }
    // why: HomeRoute es el startDestination del NavHost, así que apilar hasta ahí vacía el historial — #134
    val goHome: () -> Unit = {
        navController.navigate(initialSection(user).route()) {
            popUpTo<HomeRoute> { inclusive = true }
            launchSingleTop = true
        }
    }
    val openSection: (NavSection) -> Unit = { section ->
        navController.navigate(section.route()) {
            popUpTo(navController.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(
                            text = user.fullName.ifBlank { user.username },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.nav_drawer_role, user.role.label()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    groups.forEach { group ->
                        Text(
                            text = stringResource(group.group.labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(horizontal = 24.dp, vertical = 8.dp)
                                .semantics { heading() },
                        )
                        group.sections.forEach { section ->
                            NavigationDrawerItem(
                                label = { Text(stringResource(section.labelRes)) },
                                icon = {
                                    Icon(
                                        imageVector = section.icon(selected = section == selected),
                                        contentDescription = null,
                                    )
                                },
                                selected = section == selected,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    openSection(section)
                                },
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(
                                    currentEntry.contextTitleRes() ?: selected?.labelRes ?: R.string.nav_home,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            if (currentEntry.isTopLevelDestination()) {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(
                                        Icons.Filled.Menu,
                                        contentDescription = stringResource(R.string.nav_menu),
                                    )
                                }
                            } else {
                                IconButton(onClick = goBack) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.nav_back),
                                    )
                                }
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
                    SyncStatusIndicator(
                        state = syncState,
                        onClick = { showSyncSheet = true },
                    )
                }
            },
            bottomBar = {
                // why: ocultar la barra inferior en formularios y pantallas secundarias recupera ~80dp bajo IME — #226
                if (showBottomBar) {
                    NavigationBar {
                        bottom.forEach { section ->
                            NavigationBarItem(
                                selected = section == bottomSelected,
                                onClick = { openSection(section) },
                                icon = {
                                    Icon(
                                        imageVector = section.icon(selected = section == bottomSelected),
                                        contentDescription = null,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(section.labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
                // why: evita doble padding inferior al combinar Scaffold con imePadding() en formularios — #226
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                composable<HomeRoute> {
                    DashboardScreen(
                        user = user,
                        onOpenAgenda = { status, date ->
                            navController.navigate(AgendaRoute(status = status, date = date))
                        },
                        onNewAppointment = { navController.navigate(AppointmentFormRoute()) },
                        onOpenSearch = { navController.navigate(SearchRoute) { launchSingleTop = true } },
                        onNewClient = { navController.navigate(ClientFormRoute()) },
                        onOpenAppointment = { localId ->
                            navController.navigate(AppointmentDetailRoute(localId))
                        },
                        onOpenHelp = { navController.navigate(HelpRoute) { launchSingleTop = true } },
                        onOpenSyncStatus = { showSyncSheet = true },
                        onOpenTodo = { key ->
                            when (dashboardTodoTarget(key)) {
                                DashboardTodoTarget.SETTINGS -> {
                                    navController.navigate(SettingsRoute) { launchSingleTop = true }
                                }

                                DashboardTodoTarget.INVOICE_SERIES -> {
                                    if (user.hasPermission(Permissions.INVOICE_SERIE_VIEW)) {
                                        navController.navigate(InvoiceSeriesRoute) { launchSingleTop = true }
                                    }
                                }

                                DashboardTodoTarget.USERS -> {
                                    if (user.hasPermission(Permissions.USER_VIEW)) {
                                        navController.navigate(UsersRoute) { launchSingleTop = true }
                                    }
                                }

                                null -> Unit
                            }
                        },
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<ClientDetailRoute> {
                    if (user.hasPermission(Permissions.CLIENT_VIEW)) {
                        ClientDetailScreen(
                            canEdit = user.hasPermission(Permissions.CLIENT_CHANGE),
                            canAddAnimal = user.hasPermission(Permissions.ANIMAL_ADD),
                            canDelete = user.hasPermission(Permissions.CLIENT_DELETE),
                            canViewPayments = user.hasPermission(Permissions.PAYMENT_VIEW),
                            canViewClinical = Permissions.CLINICAL_VIEW.any { user.hasPermission(it) },
                            canViewAnimals = user.hasPermission(Permissions.ANIMAL_VIEW),
                            canScheduleAppointment = user.hasPermission(Permissions.APPOINTMENT_ADD),
                            canViewDocuments = user.hasPermission(Permissions.CLIENT_VIEW),
                            onOpenDocuments = { serverId, name ->
                                navController.navigate(
                                    DocumentsRoute(clientId = serverId, subjectName = name),
                                )
                            },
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
                            onDeleted = {
                                navController.popBackStack()
                                scope.launch { snackbarHostState.showSnackbar(clientDeletedMessage) }
                            },
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<ClientFormRoute> {
                    if (user.hasPermission(Permissions.CLIENT_ADD) ||
                        user.hasPermission(Permissions.CLIENT_CHANGE)
                    ) {
                        ClientFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                            canViewDocuments = user.hasPermission(Permissions.ANIMAL_VIEW),
                            onOpenDocuments = { serverId, name ->
                                navController.navigate(
                                    DocumentsRoute(animalId = serverId, subjectName = name),
                                )
                            },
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<ConsultationFormRoute> {
                    if (user.hasPermission(Permissions.CONSULTATION_ADD)) {
                        ConsultationFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<VaccineFormRoute> {
                    if (user.hasPermission(Permissions.VACCINE_ADD)) {
                        VaccineFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<ExamFormRoute> {
                    if (user.hasPermission(Permissions.EXAM_ADD)) {
                        ExamFormScreen(
                            canQuickCreateName = user.canQuickCreateExamName(),
                            onDone = { navController.popBackStack() },
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<AgendaRoute> { entry ->
                    if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) {
                        val route = entry.toRoute<AgendaRoute>()
                        AgendaScreen(
                            canAdd = user.hasPermission(Permissions.APPOINTMENT_ADD),
                            canChange = user.hasPermission(Permissions.APPOINTMENT_CHANGE),
                            onOpen = { localId ->
                                navController.navigate(AppointmentDetailRoute(localId))
                            },
                            onNew = { date -> navController.navigate(AppointmentFormRoute(date = date)) },
                            initialDate = route.date,
                            initialStatus = route.date?.let { route.status.orEmpty() },
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                            onDeleted = {
                                navController.popBackStack()
                                scope.launch { snackbarHostState.showSnackbar(appointmentDeletedMessage) }
                            },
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<PaymentDetailRoute> {
                    if (user.hasPermission(Permissions.PAYMENT_VIEW)) {
                        PaymentDetailScreen(canChange = user.hasPermission(Permissions.PAYMENT_CHANGE))
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<EmailHistoryRoute> {
                    if (user.hasPermission(Permissions.CONFIG_VIEW_DOCUMENT)) {
                        EmailHistoryScreen()
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<FinanceRoute> {
                    if (NavSection.FINANCE.isVisibleFor(user)) {
                        FinanceScreen(
                            canOpenUnpaid = user.hasPermission(Permissions.PAYMENT_VIEW),
                            onOpenUnpaid = { clientId, clientName ->
                                navController.navigate(
                                    PaymentsRoute(clientId = clientId, clientName = clientName),
                                )
                            },
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<StockProductFormRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_ADD) ||
                        user.hasPermission(Permissions.INVENTORY_CHANGE)
                    ) {
                        StockProductFormScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<StockMovementRoute> {
                    if (user.hasPermission(Permissions.INVENTORY_MOVEMENT_ADD)) {
                        StockMovementScreen(onDone = { navController.popBackStack() })
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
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
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<DocumentsRoute> {
                    if (NavSection.DOCUMENTS.isVisibleFor(user)) {
                        DocumentsScreen(
                            canUpload = user.canManageDocuments(),
                            canDelete = user.canManageDocuments(),
                            canViewTemplates = user.canViewTemplates(),
                            onOpenTemplates = {
                                navController.navigate(TemplatesRoute) { launchSingleTop = true }
                            },
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<TemplatesRoute> {
                    if (user.canViewTemplates()) {
                        TemplatesScreen(
                            canAdd = user.hasPermission(Permissions.CONFIG_ADD_DOCUMENT),
                            canChange = user.hasPermission(Permissions.CONFIG_CHANGE_DOCUMENT),
                            canDelete = user.hasPermission(Permissions.CONFIG_DELETE_DOCUMENT),
                        )
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<UsersRoute> {
                    if (user.hasPermission(Permissions.USER_VIEW)) {
                        UsersScreen(user = user)
                    } else {
                        ForbiddenScreen(onBackHome = goHome)
                    }
                }
                composable<SettingsRoute> {
                    SettingsScreen(
                        user = user,
                        onOpenInvoiceSeries = { navController.navigate(InvoiceSeriesRoute) },
                        onRestartOnboarding = onboardingViewModel::restart,
                        onOpenHelp = { navController.navigate(HelpRoute) { launchSingleTop = true } },
                        onOpenEmailHistory = { navController.navigate(EmailHistoryRoute) },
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
                        pendingCount = syncState.pendingCount + syncState.conflictCount,
                    )
                }
            }
        }
    }
    }

    if (onboarding.visible) {
        OnboardingDialog(user = user, onDismiss = onboardingViewModel::dismiss)
    }

    if (showSyncSheet) {
        SyncStatusSheet(
            state = syncState,
            canViewClients = user.hasPermission(Permissions.CLIENT_VIEW),
            canViewAnimals = user.hasPermission(Permissions.ANIMAL_VIEW),
            canViewAppointments = user.hasPermission(Permissions.APPOINTMENT_VIEW),
            onRetry = syncStatusViewModel::retryNow,
            onOpenClient = { localId ->
                showSyncSheet = false
                if (user.hasPermission(Permissions.CLIENT_VIEW)) {
                    navController.navigate(ClientDetailRoute(localId))
                }
            },
            onOpenAnimal = { localId ->
                showSyncSheet = false
                if (user.hasPermission(Permissions.ANIMAL_VIEW)) {
                    navController.navigate(AnimalDetailRoute(localId))
                }
            },
            onOpenAppointment = { localId ->
                showSyncSheet = false
                if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) {
                    navController.navigate(AppointmentDetailRoute(localId))
                }
            },
            onDismiss = { showSyncSheet = false },
        )
    }
}

@Composable
private fun ForbiddenScreen(onBackHome: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.error_forbidden),
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onBackHome) {
            Text(stringResource(R.string.forbidden_back_home))
        }
    }
}

private fun NavBackStackEntry?.isTopLevelDestination(): Boolean {
    val entry = this ?: return true
    return when {
        entry.destination.hasRoute<HomeRoute>() -> true
        entry.destination.hasRoute<ClientsRoute>() -> true
        entry.destination.hasRoute<AnimalsRoute>() -> true
        entry.destination.hasRoute<AgendaRoute>() -> true
        entry.destination.hasRoute<SearchRoute>() -> true
        entry.destination.hasRoute<RemindersRoute>() -> true
        entry.destination.hasRoute<PaymentsRoute>() -> true
        entry.destination.hasRoute<DocumentsRoute>() -> true
        entry.destination.hasRoute<FinanceRoute>() -> true
        entry.destination.hasRoute<StockRoute>() -> true
        entry.destination.hasRoute<UsersRoute>() -> true
        entry.destination.hasRoute<SettingsRoute>() -> true
        entry.destination.hasRoute<HelpRoute>() -> true
        entry.destination.hasRoute<ProfileRoute>() -> true
        else -> false
    }
}

private fun NavBackStackEntry?.contextTitleRes(): Int? {
    val entry = this ?: return null
    val destination = entry.destination
    return when {
        destination.hasRoute<HomeRoute>() -> R.string.nav_home
        destination.hasRoute<ClientsRoute>() -> R.string.nav_clients
        destination.hasRoute<ClientDetailRoute>() -> R.string.client_detail_title
        destination.hasRoute<ClientFormRoute>() ->
            if (
                entry.toRoute<ClientFormRoute>().localId == null &&
                entry.toRoute<ClientFormRoute>().serverId == null
            ) {
                R.string.client_new
            } else {
                R.string.client_edit
            }
        destination.hasRoute<AnimalsRoute>() -> R.string.nav_animals
        destination.hasRoute<AnimalDetailRoute>() -> R.string.animal_detail_title
        destination.hasRoute<AnimalFormRoute>() ->
            if (entry.toRoute<AnimalFormRoute>().localId == null) {
                R.string.animal_new
            } else {
                R.string.animal_edit
            }
        destination.hasRoute<ConsultationFormRoute>() -> R.string.clinical_new_consultation
        destination.hasRoute<VaccineFormRoute>() -> R.string.clinical_new_vaccine
        destination.hasRoute<ExamFormRoute>() -> R.string.clinical_new_exam
        destination.hasRoute<BoostersRoute>() -> R.string.clinical_boosters_title
        destination.hasRoute<AgendaRoute>() -> R.string.nav_agenda
        destination.hasRoute<AppointmentDetailRoute>() -> R.string.appointment_detail
        destination.hasRoute<AppointmentFormRoute>() ->
            if (entry.toRoute<AppointmentFormRoute>().localId == null) {
                R.string.appointment_new
            } else {
                R.string.appointment_edit
            }
        destination.hasRoute<SearchRoute>() -> R.string.nav_search
        destination.hasRoute<RemindersRoute>() -> R.string.nav_reminders
        destination.hasRoute<PaymentsRoute>() -> R.string.nav_payments
        destination.hasRoute<FinanceRoute>() -> R.string.finance_title
        destination.hasRoute<ChargeRoute>() -> R.string.payment_charge_title
        destination.hasRoute<PaymentDetailRoute>() -> R.string.payment_detail_title
        destination.hasRoute<InvoiceSeriesRoute>() -> R.string.invoicing_series_title
        destination.hasRoute<EmailHistoryRoute>() -> R.string.email_history_title
        destination.hasRoute<StockRoute>() -> R.string.nav_stock
        destination.hasRoute<StockDetailRoute>() -> R.string.stock_detail_title
        destination.hasRoute<StockProductFormRoute>() ->
            if (entry.toRoute<StockProductFormRoute>().productId == null) {
                R.string.stock_product_title_new
            } else {
                R.string.stock_product_title_edit
            }
        destination.hasRoute<StockMovementRoute>() -> R.string.stock_movement_title
        destination.hasRoute<StockAlertsRoute>() -> R.string.stock_alerts_title
        destination.hasRoute<DocumentsRoute>() -> R.string.nav_documents
        destination.hasRoute<TemplatesRoute>() -> R.string.templates_title
        destination.hasRoute<UsersRoute>() -> R.string.nav_users
        destination.hasRoute<SettingsRoute>() -> R.string.nav_settings
        destination.hasRoute<HelpRoute>() -> R.string.nav_help
        destination.hasRoute<ProfileRoute>() -> R.string.nav_profile
        else -> null
    }
}

internal fun selectedBottomSection(
    current: NavSection?,
    bottom: List<NavSection>,
): NavSection? = current?.takeIf { it in bottom }

private fun NavBackStackEntry?.currentSection(): NavSection? {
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
        entry.destination.hasRoute<FinanceRoute>() -> NavSection.FINANCE
        entry.destination.hasRoute<StockRoute>() ||
            entry.destination.hasRoute<StockDetailRoute>() ||
            entry.destination.hasRoute<StockProductFormRoute>() ||
            entry.destination.hasRoute<StockMovementRoute>() ||
            entry.destination.hasRoute<StockAlertsRoute>() -> NavSection.STOCK
        entry.destination.hasRoute<DocumentsRoute>() ||
            entry.destination.hasRoute<TemplatesRoute>() -> NavSection.DOCUMENTS
        entry.destination.hasRoute<SettingsRoute>() ||
            entry.destination.hasRoute<InvoiceSeriesRoute>() ||
            entry.destination.hasRoute<EmailHistoryRoute>() -> NavSection.SETTINGS
        entry.destination.hasRoute<HelpRoute>() -> NavSection.HELP
        entry.destination.hasRoute<ProfileRoute>() -> NavSection.PROFILE
        else -> null
    }
}

private fun NavSection.route(): Any = when (this) {
    NavSection.HOME -> HomeRoute
    NavSection.CLIENTS -> ClientsRoute
    NavSection.ANIMALS -> AnimalsRoute
    NavSection.AGENDA -> AgendaRoute()
    NavSection.SEARCH -> SearchRoute
    NavSection.REMINDERS -> RemindersRoute
    NavSection.PAYMENTS -> PaymentsRoute()
    NavSection.DOCUMENTS -> DocumentsRoute()
    NavSection.FINANCE -> FinanceRoute
    NavSection.STOCK -> StockRoute
    NavSection.USERS -> UsersRoute
    NavSection.SETTINGS -> SettingsRoute
    NavSection.HELP -> HelpRoute
    NavSection.PROFILE -> ProfileRoute
}
