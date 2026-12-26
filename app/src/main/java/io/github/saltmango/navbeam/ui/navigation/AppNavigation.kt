package io.github.saltmango.navbeam.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutQuad
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.saltmango.navbeam.NavBeamApplication
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.maps.JourneyMapSaveResult
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.AppUpdateDialog
import io.github.saltmango.navbeam.ui.components.BatteryOptimizationDialog
import io.github.saltmango.navbeam.ui.components.CrashReportDialog
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.PermissionsModalDialog
import io.github.saltmango.navbeam.ui.screens.*
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.AppEvent
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.IncomingProfileImportState
import io.github.saltmango.navbeam.viewmodel.MenuViewModel
import io.github.saltmango.navbeam.viewmodel.NavBeamViewModelFactory
import io.github.saltmango.navbeam.viewmodel.OfflineZonesViewModel
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel
import io.github.saltmango.navbeam.viewmodel.RidesViewModel
import io.github.saltmango.navbeam.viewmodel.RouteEvent
import io.github.saltmango.navbeam.viewmodel.RoutePrefetchCommand
import io.github.saltmango.navbeam.viewmodel.RouteViewModel
import io.github.saltmango.navbeam.viewmodel.SavedMapsViewModel

sealed class Screen(val route: String) {
    object Login : Screen("login")
    object ProfileSetup : Screen("profile_setup")
    object Home : Screen("home")
    object Route : Screen("route")
    object AndroidAuto : Screen("android_auto")
    object AndroidAutoPreview : Screen("android_auto_preview")
    object Dash : Screen("dash")
    object Menu : Screen("menu")
    object Rides : Screen("rides")
    object SavedMaps : Screen("saved_maps")
    object OfflineMaps : Screen("offline_maps?zone={zone}") {
        fun createRoute(zoneId: String? = null): String =
            if (zoneId.isNullOrBlank()) "offline_maps" else "offline_maps?zone=${android.net.Uri.encode(zoneId)}"
    }
}

private data class NavTab(val screen: Screen, val icon: ImageVector, val label: String)

private val bottomTabs = listOf(
    NavTab(Screen.Home, NavBeamIcons.Home, "Home"),
    NavTab(Screen.Route, Icons.Outlined.Directions, "Route"),
    NavTab(Screen.AndroidAuto, NavBeamIcons.Dash, "Auto"),
    NavTab(Screen.Menu, NavBeamIcons.Gear, "Menu"),
)

internal val BOTTOM_NAV_ROUTES = setOf(
    Screen.Home.route,
    Screen.Route.route,
    Screen.AndroidAuto.route,
    Screen.Dash.route,
    Screen.Menu.route,
    Screen.Rides.route,
    Screen.SavedMaps.route,
)

internal fun shouldShowBottomNav(route: String?): Boolean = route in BOTTOM_NAV_ROUTES

internal fun bottomTabRoutes(): List<String> = bottomTabs.map { it.screen.route }

@Composable
fun AppNavigation(
    appViewModel: AppViewModel = viewModel(factory = NavBeamViewModelFactory),
    dashViewModel: DashViewModel = viewModel(factory = NavBeamViewModelFactory),
    routeViewModel: RouteViewModel = viewModel(factory = NavBeamViewModelFactory),
    androidAutoViewModel: io.github.saltmango.navbeam.viewmodel.AndroidAutoViewModel = viewModel(factory = NavBeamViewModelFactory),
    ridesViewModel: RidesViewModel = viewModel(factory = NavBeamViewModelFactory),
    profileSetupViewModel: ProfileSetupViewModel = viewModel(factory = NavBeamViewModelFactory),
    menuViewModel: MenuViewModel = viewModel(factory = NavBeamViewModelFactory),
    offlineZonesViewModel: OfflineZonesViewModel = viewModel(factory = NavBeamViewModelFactory),
    savedMapsViewModel: SavedMapsViewModel = viewModel(factory = NavBeamViewModelFactory),
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val batteryOptLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel.refreshSystemReadiness()
    }

    var canInstallUpdates by remember { mutableStateOf(appViewModel.canInstallUpdates()) }
    val startupInstallPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        canInstallUpdates = appViewModel.canInstallUpdates()
        appViewModel.onStartupInstallPermissionResult()
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appViewModel.refreshSystemReadiness()
                canInstallUpdates = appViewModel.canInstallUpdates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(appViewModel) {
        appViewModel.events.collect { event ->
            when (event) {
                is AppEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is AppEvent.RequestInstallPermission -> {
                    val launched = runCatching {
                        startupInstallPermLauncher.launch(event.primaryIntent)
                    }.isSuccess || runCatching {
                        startupInstallPermLauncher.launch(event.fallbackIntent)
                    }.isSuccess
                    if (!launched) {
                        Toast.makeText(ctx, "Unable to open install permission settings", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    LaunchedEffect(routeViewModel) {
        routeViewModel.events.collect { event ->
            when (event) {
                is RouteEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val journeyMapEvents = remember(ctx) {
        (ctx.applicationContext as? NavBeamApplication)?.container?.journeyMapEvents
    }
    LaunchedEffect(journeyMapEvents) {
        journeyMapEvents?.collect { result ->
            when (result) {
                is JourneyMapSaveResult.Saved -> {
                    Toast.makeText(ctx, "Journey map saved to Menu → Saved Maps", Toast.LENGTH_LONG).show()
                }
                JourneyMapSaveResult.TooShort -> {
                    Toast.makeText(ctx, "Move a bit further to save a journey map", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(currentRoute) {
        currentRoute?.let { appViewModel.logScreen(it) }
    }

    LaunchedEffect(currentRoute) {
        if (currentRoute != null && currentRoute != Screen.Login.route) {
            appViewModel.checkPendingCrashReport()
        }
        if (currentRoute == Screen.Home.route) {
            val showingPermissionsPrompt = appViewModel.checkFirstTimePermissionsModal()
            if (!showingPermissionsPrompt) {
                appViewModel.checkBatteryOptimizationModal()
            }
            appViewModel.checkUpdatesOnLaunchIfEnabled()
        }
    }

    fun navigateTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val startDest = remember {
        appViewModel.resolveStartDestination(
            loginRoute = Screen.Login.route,
            profileSetupRoute = Screen.ProfileSetup.route,
            homeRoute = Screen.Home.route,
        )
    }

    val showBottomNav = shouldShowBottomNav(currentRoute)
    val routeState by routeViewModel.state.collectAsState()
    val themeMode by appViewModel.themeMode.collectAsState()
    val incomingProfileImport by appViewModel.incomingProfileImport.collectAsState()
    val pendingCrashReport by appViewModel.pendingCrashReport.collectAsState()
    val showBatteryOptimizationModal by appViewModel.showBatteryOptimizationModal.collectAsState()
    val showFirstTimePermissionsModal by appViewModel.showFirstTimePermissionsModal.collectAsState()
    val updateState by appViewModel.updateState.collectAsState()
    val showStartupUpdatePrompt by appViewModel.showStartupUpdatePrompt.collectAsState()

    LaunchedEffect(routeState.destination?.lat, routeState.destination?.lng) {
        val d = routeState.destination
        if (d != null) dashViewModel.prefetchTiles(d.lat, d.lng)
    }

    LaunchedEffect(routeViewModel, dashViewModel) {
        routeViewModel.prefetchCommands.collect { cmd ->
            when (cmd) {
                is RoutePrefetchCommand.PrefetchCorridors -> {
                    cmd.geometries.forEach { dashViewModel.prefetchRoute(it, persistent = cmd.persistent) }
                }
                is RoutePrefetchCommand.SetDestinationAndPrefetch -> {
                    dashViewModel.setDestination(
                        name = cmd.name,
                        lat = cmd.lat,
                        lng = cmd.lng,
                        precomputedRoute = cmd.route,
                    )
                    dashViewModel.prefetchRoute(cmd.geometry, persistent = cmd.persistent)
                }
            }
        }
    }

    LaunchedEffect(routeState.pendingNavigate, currentRoute) {
        if (routeState.pendingNavigate && currentRoute != null && currentRoute != Screen.Login.route) {
            if (currentRoute != Screen.Route.route) {
                navController.navigate(Screen.Route.route) { launchSingleTop = true }
            }
            routeViewModel.onNavigated()
        }
    }

    LaunchedEffect(incomingProfileImport, currentRoute) {
        if (incomingProfileImport !is IncomingProfileImportState.Idle &&
            currentRoute != null &&
            currentRoute != Screen.ProfileSetup.route
        ) {
            navController.navigate(Screen.ProfileSetup.route) { launchSingleTop = true }
        }
    }

    NavBeamTheme(mode = themeMode) {
        val colors = NavBeamTheme.colors

        Column(
            Modifier
                .fillMaxSize()
                .background(colors.bg1),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .background(colors.bg1)
                    .clipToBounds(),
            ) {
                val tabRoutes = remember { bottomTabRoutes() }
                fun getTabIndex(route: String?): Int = tabRoutes.indexOf(route)

                NavHost(
                    navController = navController,
                    startDestination = startDest,
                    enterTransition = {
                        val from = getTabIndex(initialState.destination.route)
                        val to = getTabIndex(targetState.destination.route)
                        if (from == -1 || to == -1) {
                            slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300, easing = EaseOutQuad)) + fadeIn(tween(200))
                        } else if (to > from) {
                            slideInHorizontally(initialOffsetX = { it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeIn(tween(200))
                        } else {
                            slideInHorizontally(initialOffsetX = { -it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeIn(tween(200))
                        }
                    },
                    exitTransition = {
                        val from = getTabIndex(initialState.destination.route)
                        val to = getTabIndex(targetState.destination.route)
                        if (from == -1 || to == -1) {
                            slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(300, easing = EaseOutQuad)) + fadeOut(tween(200))
                        } else if (to > from) {
                            slideOutHorizontally(targetOffsetX = { -it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeOut(tween(200))
                        } else {
                            slideOutHorizontally(targetOffsetX = { it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeOut(tween(200))
                        }
                    },
                    popEnterTransition = {
                        val from = getTabIndex(initialState.destination.route)
                        val to = getTabIndex(targetState.destination.route)
                        if (from == -1 || to == -1) {
                            slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(300, easing = EaseOutQuad)) + fadeIn(tween(200))
                        } else if (to > from) {
                            slideInHorizontally(initialOffsetX = { it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeIn(tween(200))
                        } else {
                            slideInHorizontally(initialOffsetX = { -it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeIn(tween(200))
                        }
                    },
                    popExitTransition = {
                        val from = getTabIndex(initialState.destination.route)
                        val to = getTabIndex(targetState.destination.route)
                        if (from == -1 || to == -1) {
                            slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(300, easing = EaseOutQuad)) + fadeOut(tween(200))
                        } else if (to > from) {
                            slideOutHorizontally(targetOffsetX = { -it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeOut(tween(200))
                        } else {
                            slideOutHorizontally(targetOffsetX = { it / 6 }, animationSpec = tween(250, easing = EaseOutQuad)) + fadeOut(tween(200))
                        }
                    },
                ) {
                    composable(Screen.Login.route) {
                        LoginScreen(
                            themeMode = themeMode,
                            onThemeModeChange = { appViewModel.setThemeMode(it) },
                            onContinue = {
                                val nextRoute = appViewModel.continueFromLogin(
                                    profileSetupRoute = Screen.ProfileSetup.route,
                                    homeRoute = Screen.Home.route,
                                )
                                navController.navigate(nextRoute) {
                                    if (nextRoute == Screen.Home.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            },
                        )
                    }

                    composable(Screen.ProfileSetup.route) {
                        val prevRoute = navController.previousBackStackEntry?.destination?.route
                        val isFromApp = appViewModel.isOnboarded() &&
                            prevRoute != null &&
                            prevRoute != Screen.Login.route
                        ProfileSetupScreen(
                            profileSetupViewModel = profileSetupViewModel,
                            appViewModel = appViewModel,
                            dashViewModel = dashViewModel,
                            onComplete = {
                                appViewModel.completeOnboarding()
                                navController.navigate(Screen.Home.route) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            onBack = if (isFromApp) {
                                { navController.popBackStack() }
                            } else null,
                            onSkip = if (!isFromApp) {
                                {
                                    appViewModel.skipProfileSetup()
                                    navController.navigate(Screen.Home.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            } else null,
                            isOnboarding = !isFromApp,
                        )
                    }

                    composable(Screen.Home.route) {
                        val aaUi by androidAutoViewModel.uiState.collectAsState()
                        HomeScreen(
                            appViewModel = appViewModel,
                            menuViewModel = menuViewModel,
                            profileSetupViewModel = profileSetupViewModel,
                            routeViewModel = routeViewModel,
                            ridesViewModel = ridesViewModel,
                            dashViewModel = dashViewModel,
                            aaUi = aaUi,
                            onStopAa = dashViewModel::stopAa,
                            onNavigate = { dest ->
                                when (dest) {
                                    "route" -> navigateTab(Screen.Route.route)
                                    "dash" -> navigateTab(Screen.Dash.route)
                                    "android_auto" -> navigateTab(Screen.AndroidAuto.route)
                                    "android_auto_preview" -> navController.navigate(Screen.AndroidAutoPreview.route)
                                    "rides" -> navController.navigate(Screen.Rides.route)
                                    "menu" -> navigateTab(Screen.Menu.route)
                                    "profile_setup" -> navController.navigate(Screen.ProfileSetup.route)
                                    "offline_maps" -> navController.navigate(Screen.OfflineMaps.createRoute())
                                }
                            },
                        )
                    }

                    composable(Screen.Route.route) {
                        RouteScreen(
                            routeViewModel = routeViewModel,
                            dashViewModel = dashViewModel,
                            appViewModel = appViewModel,
                            menuViewModel = menuViewModel,
                            profileSetupViewModel = profileSetupViewModel,
                            onOpenOfflineZones = { zone ->
                                navController.navigate(Screen.OfflineMaps.createRoute(zone?.value))
                            },
                            onSentToDash = {
                                navController.navigate(Screen.Dash.route) {
                                    popUpTo(Screen.Home.route)
                                }
                            },
                        )
                    }

                    composable(Screen.Dash.route) {
                        DashScreen(
                            routeViewModel = routeViewModel,
                            vm = dashViewModel,
                            appViewModel = appViewModel,
                            menuViewModel = menuViewModel,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTab(Screen.Home.route)
                                }
                            },
                            onStopNavigation = {
                                routeViewModel.clear()
                                navController.popBackStack(Screen.Home.route, inclusive = false)
                            },
                        )
                    }

                    composable(Screen.Menu.route) {
                        MenuScreen(
                            appViewModel = appViewModel,
                            dashViewModel = dashViewModel,
                            menuViewModel = menuViewModel,
                            onNavigate = { dest ->
                                when (dest) {
                                    "rides" -> navController.navigate(Screen.Rides.route)
                                    "saved_maps" -> navController.navigate(Screen.SavedMaps.route)
                                    "dash" -> navigateTab(Screen.Dash.route)
                                    "profile_setup" -> navController.navigate(Screen.ProfileSetup.route)
                                    "offline_maps" -> navController.navigate(Screen.OfflineMaps.createRoute())
                                }
                            },
                        )
                    }

                    composable(Screen.AndroidAuto.route) {
                        AndroidAutoScreen(
                            viewModel = androidAutoViewModel,
                            dashViewModel = dashViewModel,
                            appViewModel = appViewModel,
                            onOpenPreview = { navController.navigate(Screen.AndroidAutoPreview.route) },
                        )
                    }

                    composable(Screen.AndroidAutoPreview.route) {
                        AndroidAutoPreviewScreen(
                            viewModel = androidAutoViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Screen.Rides.route) {
                        RidesScreen(
                            ridesViewModel = ridesViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Screen.SavedMaps.route) {
                        val mapSystem by routeViewModel.activeMapSystem.collectAsState()
                        val menuUi by menuViewModel.uiState.collectAsState()
                        val isMapReady = if (mapSystem.capabilities.requiresApiKey) {
                            menuUi.hasRequiredMapsKey
                        } else {
                            !mapSystem.capabilities.requiresOfflineZones || routeState.downloadedZones.isNotEmpty()
                        }
                        val currentOsmTheme = OsmMapTheme.resolve(
                            menuUi.osmMapTheme,
                            menuUi.dashStyle.resolve(androidx.compose.foundation.isSystemInDarkTheme()),
                        )
                        SavedMapsScreen(
                            viewModel = savedMapsViewModel,
                            mapSystem = mapSystem,
                            activeApiKey = menuUi.activeApiKey,
                            osmMapTheme = currentOsmTheme,
                            isMapReady = isMapReady,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Screen.OfflineMaps.route,
                        arguments = listOf(
                            navArgument("zone") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        OfflineZonesScreen(
                            viewModel = offlineZonesViewModel,
                            highlightedZoneId = entry.arguments?.getString("zone"),
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }

            pendingCrashReport?.let { crash ->
                CrashReportDialog(
                    state = crash,
                    onReportGitHub = appViewModel::reportCrashOnGitHub,
                    onShareZip = appViewModel::shareCrashZip,
                    onDismiss = appViewModel::dismissCrashReport,
                )
            }

            if (showFirstTimePermissionsModal &&
                currentRoute == Screen.Home.route &&
                pendingCrashReport == null
            ) {
                PermissionsModalDialog(
                    includeLocation = false,
                    title = "App permissions",
                    subtitle = "Enable dash, audio, call & update permissions",
                    noteText = "Location permission is skipped here and only requested when you start GPS navigation.",
                    primaryDismissLabel = "Continue",
                    onPermissionsChanged = {
                        appViewModel.refreshSystemReadiness()
                        menuViewModel.refreshState()
                        canInstallUpdates = appViewModel.canInstallUpdates()
                    },
                    onDismiss = appViewModel::dismissFirstTimePermissionsModal,
                )
            }

            if (showBatteryOptimizationModal &&
                currentRoute == Screen.Home.route &&
                pendingCrashReport == null &&
                !showFirstTimePermissionsModal
            ) {
                BatteryOptimizationDialog(
                    onTurnOff = {
                        appViewModel.dismissBatteryOptimizationModal()
                        val launched = runCatching {
                            batteryOptLauncher.launch(appViewModel.batteryExemptionIntent())
                        }.isSuccess
                        if (!launched) {
                            runCatching { ctx.startActivity(appViewModel.appSettingsIntent()) }
                        }
                    },
                    onLater = appViewModel::dismissBatteryOptimizationModal,
                    onNeverShow = appViewModel::neverShowBatteryOptimizationModal,
                )
            }

            if (showStartupUpdatePrompt &&
                currentRoute == Screen.Home.route &&
                pendingCrashReport == null &&
                !showFirstTimePermissionsModal &&
                !showBatteryOptimizationModal
            ) {
                AppUpdateDialog(
                    state = updateState,
                    currentVersion = BuildConfig.VERSION_NAME,
                    canInstallPackages = canInstallUpdates,
                    showSkipVersion = true,
                    onCheckAgain = appViewModel::retryStartupUpdateCheck,
                    onDownload = appViewModel::downloadStartupUpdate,
                    onCancelDownload = appViewModel::cancelStartupUpdateDownload,
                    onInstall = appViewModel::installStartupUpdate,
                    onRequestInstallPermission = appViewModel::requestStartupInstallPermission,
                    onSkipVersion = appViewModel::skipStartupUpdateVersion,
                    onViewOnGitHub = appViewModel::openUpdateReleasePage,
                    onDismiss = appViewModel::dismissStartupUpdatePrompt,
                )
            }

            if (showBottomNav) {
                NavBeamBottomNav(
                    currentRoute = currentRoute,
                    onNavSelect = { screen -> navigateTab(screen.route) },
                )
            }
        }
    }
}

@Composable
private fun NavBeamBottomNav(
    currentRoute: String?,
    onNavSelect: (Screen) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val isDockedSheet = currentRoute == Screen.Route.route
    val shape = if (isDockedSheet) RectangleShape else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    val shadowElevation = if (isDockedSheet) 0.dp else 24.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                } else {
                    Modifier
                },
            )
            .background(colors.surf1, shape = shape)
            .navigationBarsPadding(),
    ) {
        NavBeamDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            bottomTabs.forEach { tab ->
                val active = when (tab.screen) {
                    Screen.Menu -> currentRoute in listOf(
                        Screen.Menu.route,
                        Screen.Rides.route,
                        Screen.SavedMaps.route,
                    )
                    else -> currentRoute == tab.screen.route
                }

                val pillAlpha by animateFloatAsState(
                    targetValue = if (active) 1f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "pillAlpha",
                )

                val iconTint by animateColorAsState(
                    targetValue = if (active) colors.primary else colors.textLo,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "iconTint",
                )

                val scale by animateFloatAsState(
                    targetValue = if (active) 1.12f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                    label = "iconScale",
                )

                val shadowOffset by animateDpAsState(
                    targetValue = if (active) 0.8.dp else 0.dp,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "shadowOffset",
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onNavSelect(tab.screen) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(28.dp),
                        ) {
                            if (active) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = colors.primary.copy(alpha = 0.3f * pillAlpha),
                                    modifier = Modifier
                                        .size(24.dp)
                                        .scale(scale)
                                        .offset(x = shadowOffset, y = shadowOffset),
                                )
                            }
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = iconTint,
                                modifier = Modifier
                                    .size(24.dp)
                                    .scale(scale)
                                    .offset(x = -shadowOffset, y = -shadowOffset),
                            )
                        }
                        Text(
                            text = tab.label,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = iconTint,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
            }
        }
    }
}
