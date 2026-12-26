package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.map.PrefetchProgress
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.MapRouteOption
import io.github.saltmango.navbeam.core.map.OfflineZonePreview
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.MenuEvent
import io.github.saltmango.navbeam.viewmodel.MenuViewModel
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel
import io.github.saltmango.navbeam.viewmodel.RouteViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteScreen(
    routeViewModel: RouteViewModel,
    dashViewModel: DashViewModel,
    appViewModel: AppViewModel,
    menuViewModel: MenuViewModel,
    profileSetupViewModel: ProfileSetupViewModel,
    onOpenOfflineZones: (ZoneKey?) -> Unit = {},
    onSentToDash: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val routeState by routeViewModel.state.collectAsState()
    val dest = routeState.destination
    val destName = dest?.name ?: "Set Destination"

    val savedList by routeViewModel.saved.collectAsState()
    val searchQuery by routeViewModel.searchQuery.collectAsState()
    val predictions by routeViewModel.predictions.collectAsState()
    val recents by routeViewModel.recents.collectAsState()
    val searchError by routeViewModel.searchError.collectAsState()
    val activeStopIndex by routeViewModel.activeStopIndex.collectAsState()
    val savedRoutes by routeViewModel.savedRoutes.collectAsState()

    val dashUi by dashViewModel.ui.collectAsState()
    val prefetchProgress by dashViewModel.prefetchProgress.collectAsState(initial = PrefetchProgress())
    val activeProfile by appViewModel.activeProfile.collectAsState()
    val menuUi by menuViewModel.uiState.collectAsState()
    val mapSystem by routeViewModel.activeMapSystem.collectAsState()

    val ctx = LocalContext.current

    var sent by remember { mutableStateOf(false) }
    var castMode by remember { mutableStateOf(RouteCastMode.DESTINATION) }
    var pendingCastMode by remember { mutableStateOf<RouteCastMode?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var showMissingProfileDialog by remember { mutableStateOf(false) }
    var showLoadProfileModal by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavedLocation?>(null) }
    var showQuickSettings by remember { mutableStateOf(false) }
    var showMapProviderSheet by remember { mutableStateOf(false) }
    var mapProviderSheetInitialMode by remember { mutableStateOf<MapProviderMode?>(null) }

    val isMapReady = if (mapSystem.capabilities.requiresApiKey) {
        menuUi.hasRequiredMapsKey
    } else {
        !mapSystem.capabilities.requiresOfflineZones || routeState.downloadedZones.isNotEmpty()
    }

    val scaffoldState = rememberBottomSheetScaffoldState(
        bottomSheetState = rememberStandardBottomSheetState(
            initialValue = if (dest != null) SheetValue.Expanded else SheetValue.PartiallyExpanded,
            skipHiddenState = true,
        )
    )

    LaunchedEffect(dest, isMapReady, showQuickSettings, activeStopIndex) {
        if (!isMapReady) return@LaunchedEffect
        if (
            shouldExpandRouteSheet(
                hasDestination = dest != null,
                showQuickSettings = showQuickSettings,
                isSearchingStop = activeStopIndex != null,
            )
        ) {
            scaffoldState.bottomSheetState.expand()
        } else {
            scaffoldState.bottomSheetState.partialExpand()
        }
    }

    val currentRouteColor = remember(menuUi.routeColorName, menuUi.customRouteColorHex) {
        resolveRouteColor(menuUi.routeColorName, menuUi.customRouteColorHex, colors.routeFallback)
    }
    val activeApiKey = menuUi.activeApiKey

    LaunchedEffect(Unit) {
        menuViewModel.refreshState()
        routeViewModel.onMapProviderModeChanged()
    }

    LaunchedEffect(menuUi.mapProviderMode, menuUi.hasRequiredMapsKey, activeApiKey) {
        routeViewModel.onMapProviderModeChanged()
    }

    var lastAppliedRouteOptions by remember { mutableStateOf(menuUi.routeOptions) }
    LaunchedEffect(menuUi.routeOptions) {
        if (menuUi.routeOptions != lastAppliedRouteOptions) {
            lastAppliedRouteOptions = menuUi.routeOptions
            routeViewModel.onRouteOptionsChanged()
        }
    }

    LaunchedEffect(menuViewModel) {
        menuViewModel.events.collect { event ->
            when (event) {
                is MenuEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is MenuEvent.LaunchIntent -> {
                    runCatching {
                        ctx.startActivity(event.intent)
                    }.onFailure {
                        event.fallbackToast?.let { msg ->
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                is MenuEvent.RequestInstallPermission -> Unit
            }
        }
    }

    val essentialNavPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()
    }
    val requestedNavPermissions = remember {
        buildList {
            addAll(essentialNavPermissions)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }
    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    var locationPermissionGranted by remember { mutableStateOf(hasLocationPermission()) }

    fun hasEssentialNavPermissions() = essentialNavPermissions.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    val currentDashUi by rememberUpdatedState(dashUi)
    val isSending by rememberUpdatedState(sent)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locationPermissionGranted = hasLocationPermission()
                appViewModel.refreshSystemReadiness()
                menuViewModel.refreshState()
                routeViewModel.onMapProviderModeChanged()
                if (isSending &&
                    currentDashUi.needsWifiOn &&
                    appViewModel.isWifiEnabled() &&
                    hasEssentialNavPermissions()
                ) {
                    dashViewModel.connect(autoStartProj = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun setDashDestination() {
        dashViewModel.setDestination(
            name = destName,
            lat = routeState.destination?.lat,
            lng = routeState.destination?.lng,
            stops = routeState.stops.mapNotNull { it.location },
            precomputedRoute = routeState.route,
        )
    }

    fun startDebugPreview(mode: RouteCastMode) {
        if (!BuildConfig.DEBUG) return
        if (dashUi.aaActive) {
            Toast.makeText(
                ctx,
                "Android Auto is active. Stop Android Auto before starting Preview.",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        sent = false
        val trackJourney = mode == RouteCastMode.FREE_MAP && dashUi.castTrackerEnabled
        if (mode == RouteCastMode.FREE_MAP) {
            dashViewModel.clearDestination()
        } else {
            setDashDestination()
        }
        dashViewModel.startLocalPreview(trackJourney = trackJourney)
        onSentToDash()
    }

    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel.refreshSystemReadiness()
        val resumedMode = pendingCastMode ?: RouteCastMode.DESTINATION
        pendingCastMode = null
        if (!currentDashUi.aaActive && appViewModel.areLocationProvidersEnabled()) {
            castMode = resumedMode
            sent = true
        }
    }

    fun beginConnectOrCast(mode: RouteCastMode) {
        if (dashUi.aaActive) {
            Toast.makeText(
                ctx,
                "Android Auto is active. Stop Android Auto before starting Map Stream.",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        if (!appViewModel.areLocationProvidersEnabled()) {
            Toast.makeText(
                ctx,
                "Please enable Location Services/GPS in settings.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        when (dashUi.stage) {
            ConnStage.STREAMING -> {
                if (mode == RouteCastMode.FREE_MAP) {
                    if (dashUi.destinationName != null || dashUi.hasRoute) {
                        dashViewModel.clearDestination()
                    }
                    dashViewModel.setJourneyTrackingActive(dashUi.castTrackerEnabled)
                } else {
                    setDashDestination()
                }
                onSentToDash()
            }
            ConnStage.CONNECTED -> {
                castMode = mode
                sent = true
            }
            else -> {
                val intent = appViewModel.consumeBatteryExemptionPromptIfNeeded()
                if (intent != null) {
                    pendingCastMode = mode
                    val launched = runCatching { batteryLauncher.launch(intent) }.isSuccess
                    if (!launched) {
                        pendingCastMode = null
                        castMode = mode
                        sent = true
                    }
                } else {
                    castMode = mode
                    sent = true
                }
            }
        }
    }

    val navPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { perms ->
        locationPermissionGranted = hasLocationPermission() ||
            perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val essentialOk = essentialNavPermissions.all {
            perms[it] == true || ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
        }
        val requestedMode = pendingCastMode
        pendingCastMode = null
        if (essentialOk && requestedMode != null) {
            beginConnectOrCast(requestedMode)
        }
    }

    fun launchOrRequestCast(mode: RouteCastMode) {
        if (!activeProfile.isConfigured) {
            pendingCastMode = mode
            showMissingProfileDialog = true
        } else if (hasEssentialNavPermissions()) {
            beginConnectOrCast(mode)
        } else {
            pendingCastMode = mode
            navPermLauncher.launch(requestedNavPermissions)
        }
    }

    LaunchedEffect(sent, castMode, dashUi.aaActive) {
        if (sent) {
            if (dashUi.aaActive) {
                sent = false
                return@LaunchedEffect
            }
            val trackJourney = castMode == RouteCastMode.FREE_MAP && dashUi.castTrackerEnabled
            if (castMode == RouteCastMode.FREE_MAP) {
                dashViewModel.clearDestination()
            } else {
                setDashDestination()
            }
            if (dashUi.stage == ConnStage.CONNECTED) {
                dashViewModel.startProjection(trackJourney = trackJourney)
            } else if (dashUi.stage != ConnStage.STREAMING) {
                dashViewModel.connect(autoStartProj = true, trackJourney = trackJourney)
            }
        }
    }

    LaunchedEffect(sent, dashUi.stage) {
        if (dashUi.stage == ConnStage.STREAMING && sent) {
            onSentToDash()
            sent = false
        }
    }

    LaunchedEffect(isMapReady) {
        if (isMapReady && !hasLocationPermission()) {
            pendingCastMode = null
            navPermLauncher.launch(requestedNavPermissions)
        }
    }

    BackHandler(enabled = sent) {
        dashViewModel.disconnect()
        sent = false
    }

    val density = LocalDensity.current
    val sheetPeekHeight = 100.dp
    val peekHeightPx = with(density) { sheetPeekHeight.roundToPx() }
    var scaffoldHeightPx by remember { mutableIntStateOf(0) }
    var topOverlayHeightPx by remember { mutableIntStateOf(0) }
    var settledBottomOverlapPx by remember { mutableIntStateOf(peekHeightPx) }
    val sheetBottomOverlapPx: () -> Int = {
        val offset = runCatching { scaffoldState.bottomSheetState.requireOffset() }.getOrNull()
        if (offset != null && offset.isFinite() && scaffoldHeightPx > 0) {
            (scaffoldHeightPx - offset).roundToInt().coerceIn(0, scaffoldHeightPx)
        } else {
            peekHeightPx
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow {
            val state = scaffoldState.bottomSheetState
            if (state.currentValue == state.targetValue && scaffoldHeightPx > 0) {
                sheetBottomOverlapPx()
            } else {
                null
            }
        }
            .distinctUntilChanged()
            .collect { settled ->
                if (settled != null) {
                    settledBottomOverlapPx = settled
                }
            }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            !isMapReady -> {
                RouteMapSetupPlaceholder(
                    providerMode = menuUi.mapProviderMode,
                    hasDownloadedOsmZones = routeState.downloadedZones.isNotEmpty(),
                    hasGoogleApiKey = menuUi.directionsApiKey.isNotBlank() || menuUi.routesApiKey.isNotBlank(),
                    onDownloadOsm = {
                        menuViewModel.setMapProviderMode(MapProviderMode.OSM)
                        routeViewModel.onMapProviderModeChanged()
                        if (routeState.downloadedZones.isEmpty()) {
                            onOpenOfflineZones(null)
                        }
                    },
                    onAddGoogleApiKey = {
                        mapProviderSheetInitialMode = if (menuUi.mapProviderMode.requiresGoogleKey) {
                            menuUi.mapProviderMode
                        } else {
                            MapProviderMode.DIRECTIONS
                        }
                        showMapProviderSheet = true
                    },
                )
            }
            else -> {
                BottomSheetScaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { scaffoldHeightPx = it.height },
                    scaffoldState = scaffoldState,
                    sheetPeekHeight = sheetPeekHeight,
                    sheetContainerColor = colors.surf1,
                    sheetTonalElevation = 0.dp,
                    sheetShadowElevation = 12.dp,
                    sheetShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    sheetDragHandle = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 36.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(colors.line3),
                            )
                        }
                    },
                    sheetContent = {
                        RouteSheetContent(
                            routeState = routeState,
                            savedList = savedList,
                            recents = recents,
                            savedRoutes = savedRoutes,
                            prefetchProgress = prefetchProgress,
                            voiceMode = menuUi.voiceMode,
                            requiresOfflineZones = mapSystem.capabilities.requiresOfflineZones,
                            sending = sent,
                            connStage = dashUi.stage,
                            aaActive = dashUi.aaActive,
                            onStopAa = dashViewModel::stopAa,
                            travelMode = menuUi.routeOptions.travelMode,
                            onTravelModeChange = menuViewModel::setTravelMode,
                            onSelectRouteOption = routeViewModel::selectRouteOption,
                            onOpenQuickSettings = { showQuickSettings = true },
                            onClearDestination = routeViewModel::clear,
                            onSelectRecent = routeViewModel::selectRecent,
                            onLoadSavedRoute = routeViewModel::loadSavedRoute,
                            onDeleteSavedRoute = routeViewModel::deleteSavedRoute,
                            onSelectSaved = routeViewModel::selectSaved,
                            onEditSaved = { editing = it },
                            onSaveRouteOffline = {
                                routeViewModel.saveActiveRouteOffline()
                                Toast.makeText(ctx, "Route & Return directions saved for offline ride!", Toast.LENGTH_SHORT).show()
                            },
                            onVoiceModeChange = menuViewModel::setVoiceMode,
                            onStartNavigation = {
                                launchOrRequestCast(RouteCastMode.DESTINATION)
                            },
                            onToggleSaveDestination = { savedItem ->
                                if (savedItem != null) {
                                    routeViewModel.deleteSaved(savedItem)
                                } else {
                                    showSave = true
                                }
                            },
                        )
                    },
                ) { _ ->
                    val mapViewportPadding = with(density) {
                        PaddingValues(
                            top = topOverlayHeightPx.toDp(),
                            bottom = settledBottomOverlapPx.toDp(),
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(colors.surf1),
                    ) {
                        val showFloatingTravelMode = shouldShowFloatingTravelModeToggle(
                            providerMode = menuUi.mapProviderMode,
                            activeApiKey = activeApiKey,
                        )
                        val currentOsmTheme = OsmMapTheme.resolve(
                            menuUi.osmMapTheme,
                            menuUi.dashStyle.resolve(isSystemInDarkTheme()),
                        )
                        NavBeamMap(
                            system = mapSystem,
                            configKey = activeApiKey,
                            preview = MapPreview(
                                dest = dest?.let { it.lat to it.lng },
                                stops = routeState.stops.mapNotNull { it.location },
                                routePoints = routeState.route?.geometry.orEmpty(),
                                routeOptions = routeState.routeOptions.map {
                                    MapRouteOption(
                                        geometry = it.geometry,
                                        totalMeters = it.totalMeters,
                                        totalSeconds = it.totalSeconds,
                                    )
                                },
                                selectedRouteIndex = routeState.selectedRouteIndex,
                                onSelectRouteOption = routeViewModel::selectRouteOption,
                                hasLocationPermission = locationPermissionGranted,
                                fitRoute = true,
                                routeColor = currentRouteColor,
                                routeWidth = menuUi.routeLineWidth,
                                routeAnimated = menuUi.routeLineAnimated,
                                travelMode = if (showFloatingTravelMode) menuUi.routeOptions.travelMode else null,
                                onTravelModeChange = if (showFloatingTravelMode) menuViewModel::setTravelMode else null,
                                osmMapTheme = currentOsmTheme,
                                onOsmMapThemeChange = menuViewModel::setOsmMapTheme,
                                onRequestCurrentLocation = appViewModel::requestCurrentLocation,
                                onMapClick = routeViewModel::selectLocationFromMap,
                                bottomOverlayOffsetPx = sheetBottomOverlapPx,
                                viewportPadding = mapViewportPadding,
                                offlineZones = OfflineZonePreview(
                                    downloadedZones = routeState.downloadedZones,
                                    coverageIssue = routeState.zoneCoverageIssue,
                                    onOpenOfflineZones = onOpenOfflineZones,
                                    topOverlayOverlapPx = topOverlayHeightPx,
                                    settledBottomOverlapPx = settledBottomOverlapPx,
                                    onOpenMapProviderSettings = {
                                        mapProviderSheetInitialMode = MapProviderMode.DIRECTIONS
                                        showMapProviderSheet = true
                                    },
                                    hasGoogleApiKey = menuUi.directionsApiKey.isNotBlank() ||
                                        menuUi.routesApiKey.isNotBlank(),
                                ),
                            ),
                            modifier = Modifier.fillMaxSize(),
                        )

                        val minCastClearancePx = with(density) { 80.dp.roundToPx() }
                        val currentOverlapPx = sheetBottomOverlapPx()
                        val hasCastClearance = scaffoldHeightPx == 0 ||
                            (scaffoldHeightPx - topOverlayHeightPx - currentOverlapPx) >= minCastClearancePx
                        if (shouldShowFreeMapCastButton(hasDestination = dest != null, hasClearance = hasCastClearance)) {
                            val freeMapCastActive = isFreeMapCastStreaming(
                                stage = dashUi.stage,
                                destinationName = dashUi.destinationName,
                                hasRoute = dashUi.hasRoute,
                            ) || (sent && castMode == RouteCastMode.FREE_MAP)
                            RouteCastModeBar(
                                active = freeMapCastActive,
                                trackerEnabled = dashUi.castTrackerEnabled || dashUi.isTrackingJourney,
                                onCastClick = { launchOrRequestCast(RouteCastMode.FREE_MAP) },
                                onToggleTracker = {
                                    val next = !(dashUi.castTrackerEnabled || dashUi.isTrackingJourney)
                                    if (freeMapCastActive && dashUi.stage == ConnStage.STREAMING) {
                                        dashViewModel.setJourneyTrackingActive(next)
                                        Toast.makeText(
                                            ctx,
                                            if (next) "Journey tracker started" else "Saving tracked journey…",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    } else {
                                        dashViewModel.setCastTrackerEnabled(next)
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .offset { IntOffset(0, -sheetBottomOverlapPx()) }
                                    .padding(bottom = 12.dp),
                            )
                        }

                        RouteSearchOverlay(
                            stops = routeState.stops,
                            activeStopIndex = activeStopIndex,
                            searchQuery = searchQuery,
                            predictions = predictions,
                            searchError = searchError,
                            onSearchQueryChange = routeViewModel::setSearchQuery,
                            onClearSearch = routeViewModel::clearSearch,
                            onSelectPrediction = routeViewModel::selectPrediction,
                            onSelectStop = routeViewModel::setActiveStopIndex,
                            onAddStop = routeViewModel::addStop,
                            onRemoveStop = routeViewModel::removeStop,
                            onMoveStop = routeViewModel::moveStop,
                            onFinalizeStopOrder = routeViewModel::finalizeStopOrder,
                            onClearRoute = {
                                routeViewModel.clear()
                                routeViewModel.clearSearch()
                            },
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .onSizeChanged { topOverlayHeightPx = it.height },
                        )
                    }
                }
            }
        }

        if (showSave) {
            SaveLocationDialog(
                defaultName = destName,
                onSave = { name, note ->
                    routeViewModel.saveCurrentDestination(name, note)
                    showSave = false
                },
                onDismiss = { showSave = false },
            )
        }

        editing?.let { loc ->
            EditLocationDialog(
                loc = loc,
                onSave = { name, note ->
                    routeViewModel.renameSaved(loc, name, note)
                    editing = null
                },
                onDelete = {
                    routeViewModel.deleteSaved(loc)
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }

        if (showQuickSettings) {
            QuickRideSettingsSheet(
                navMode = dashUi.navMode,
                headingUp = dashUi.headingUp,
                streamQuality = dashUi.streamQuality,
                keepAwake = menuUi.keepAwake,
                routeColorName = menuUi.routeColorName,
                customRouteColorHex = menuUi.customRouteColorHex,
                routeLineWidth = menuUi.routeLineWidth,
                routeLineAnimated = menuUi.routeLineAnimated,
                showNavModeControl = true,
                onNavModeChange = dashViewModel::setNavMode,
                onToggleHeadingUp = dashViewModel::toggleHeadingUp,
                onStreamQualityChange = dashViewModel::setStreamQuality,
                onRouteColorSelect = menuViewModel::setRouteColor,
                onCustomRouteColorSave = menuViewModel::setCustomRouteColor,
                onRouteLineWidthChange = menuViewModel::setRouteLineWidth,
                onRouteLineAnimatedChange = menuViewModel::setRouteLineAnimated,
                onKeepAwakeChange = menuViewModel::setKeepAwake,
                routeOptions = menuUi.routeOptions,
                showRouteAvoidControls = true,
                onTravelModeChange = menuViewModel::setTravelMode,
                onAvoidTollsChange = menuViewModel::setAvoidTolls,
                onAvoidHighwaysChange = menuViewModel::setAvoidHighways,
                onAvoidFerriesChange = menuViewModel::setAvoidFerries,
                onDismiss = { showQuickSettings = false },
            )
        }

        if (showMapProviderSheet) {
            RouteMapProviderBottomSheet(
                selectedMode = menuUi.mapProviderMode,
                initialMode = mapProviderSheetInitialMode ?: menuUi.mapProviderMode,
                hasDirectionsKey = menuUi.directionsApiKey.isNotBlank(),
                hasRoutesKey = menuUi.routesApiKey.isNotBlank(),
                downloadedZoneCount = routeState.downloadedZones.size,
                verifyingMode = menuUi.apiKeyVerifyingMode,
                verifyError = menuUi.apiKeyVerifyError,
                onSelectMode = { mode ->
                    menuViewModel.setMapProviderMode(mode)
                    routeViewModel.onMapProviderModeChanged()
                    mapProviderSheetInitialMode = null
                },
                onVerifyAndSaveKey = { mode, key ->
                    menuViewModel.verifyAndSaveApiKey(mode, key) {
                        routeViewModel.onMapProviderModeChanged()
                        mapProviderSheetInitialMode = null
                        showMapProviderSheet = false
                    }
                },
                onClearKey = { mode ->
                    menuViewModel.saveApiKey(mode, "", alsoSelectMode = false)
                    routeViewModel.onMapProviderModeChanged()
                },
                onOpenOfflineZones = {
                    menuViewModel.clearApiKeyVerifyError()
                    mapProviderSheetInitialMode = null
                    showMapProviderSheet = false
                    onOpenOfflineZones(null)
                },
                onClearVerifyError = menuViewModel::clearApiKeyVerifyError,
                onDismiss = {
                    menuViewModel.clearApiKeyVerifyError()
                    mapProviderSheetInitialMode = null
                    showMapProviderSheet = false
                },
            )
        }

        if (sent && dashUi.stage != ConnStage.STREAMING) {
            RouteConnectingOverlay(
                dashUi = dashUi,
                hasConfiguredProfile = activeProfile.isConfigured,
                freeMap = castMode == RouteCastMode.FREE_MAP,
                trackJourney = castMode == RouteCastMode.FREE_MAP && dashUi.castTrackerEnabled,
                onCancel = {
                    dashViewModel.disconnect()
                    sent = false
                },
                onLoadProfile = {
                    dashViewModel.disconnect()
                    sent = false
                    showLoadProfileModal = true
                },
                onReconnect = {
                    if (!appViewModel.isWifiEnabled()) {
                        dashViewModel.connect(autoStartProj = true)
                        runCatching { ctx.startActivity(appViewModel.wifiPanelIntent()) }
                    } else {
                        dashViewModel.connect(autoStartProj = true)
                    }
                },
                onPreview = if (BuildConfig.DEBUG) {
                    { startDebugPreview(castMode) }
                } else {
                    null
                },
            )
        }

        if (showMissingProfileDialog) {
            AlertDialog(
                onDismissRequest = {
                    pendingCastMode = null
                    showMissingProfileDialog = false
                },
                containerColor = colors.surf1,
                title = {
                    Text(
                        text = "Display Profile Required",
                        color = colors.textHi,
                        fontFamily = GeistFamily,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Text(
                        text = "Upload or paste your motorcycle display's .json profile before starting dash navigation.",
                        color = colors.textMid,
                        fontSize = 13.5.sp,
                        fontFamily = GeistFamily,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingCastMode = null
                            showMissingProfileDialog = false
                            showLoadProfileModal = true
                        },
                    ) {
                        Text("Load Profile", color = colors.primary, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (BuildConfig.DEBUG) {
                            TextButton(
                                onClick = {
                                    val mode = pendingCastMode ?: if (dest != null) {
                                        RouteCastMode.DESTINATION
                                    } else {
                                        RouteCastMode.FREE_MAP
                                    }
                                    pendingCastMode = null
                                    showMissingProfileDialog = false
                                    startDebugPreview(mode)
                                },
                            ) {
                                Text("Preview", color = colors.warn, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        TextButton(
                            onClick = {
                                pendingCastMode = null
                                showMissingProfileDialog = false
                            },
                        ) {
                            Text("Cancel", color = colors.textMid)
                        }
                    }
                },
            )
        }

        LoadProfileModal(
            visible = showLoadProfileModal,
            profileSetupViewModel = profileSetupViewModel,
            hasActiveConnection = dashUi.stage != ConnStage.OFFLINE && dashUi.stage != ConnStage.ERROR,
            onDisconnect = dashViewModel::disconnect,
            onDismiss = { showLoadProfileModal = false },
        )
    }
}

@Composable
private fun RouteMapSetupPlaceholder(
    providerMode: MapProviderMode,
    hasDownloadedOsmZones: Boolean,
    hasGoogleApiKey: Boolean,
    onDownloadOsm: () -> Unit,
    onAddGoogleApiKey: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val isMissingGoogleKeyWithOsmReady = providerMode.requiresGoogleKey && hasDownloadedOsmZones
    val isMissingOsmWithGoogleKeyReady = !providerMode.requiresGoogleKey && !hasDownloadedOsmZones && hasGoogleApiKey
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg1)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        NavBeamCard(
            padding = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.alertTint),
                ) {
                    Icon(
                        imageVector = if (isMissingGoogleKeyWithOsmReady) NavBeamIcons.LocationPin else NavBeamIcons.Map,
                        contentDescription = null,
                        tint = colors.alert,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    text = when {
                        isMissingGoogleKeyWithOsmReady -> "${providerMode.displayName} Key Required"
                        isMissingOsmWithGoogleKeyReady -> "Offline Map Required"
                        else -> "Map Setup Required"
                    },
                    color = colors.textHi,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = GeistFamily,
                    letterSpacing = (-0.4).sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = when {
                        isMissingGoogleKeyWithOsmReady ->
                            "Add your ${providerMode.displayName} key, or switch to your downloaded offline OSM maps."
                        isMissingOsmWithGoogleKeyReady ->
                            "Download an offline OSM map or switch to Google Maps."
                        else ->
                            "Download an offline OSM map (no key needed) or add a Google API key to search places, view the map, and calculate routes."
                    },
                    color = colors.textMid,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    fontFamily = GeistFamily,
                )
            }

            NavBeamDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
            ) {
                if (isMissingGoogleKeyWithOsmReady) {
                    NavBeamButton(
                        label = "Add Google API Key",
                        icon = NavBeamIcons.Lock,
                        onClick = onAddGoogleApiKey,
                        variant = BtnVariant.Primary,
                        size = BtnSize.Md,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NavBeamButton(
                        label = "Use Offline OSM",
                        icon = NavBeamIcons.Map,
                        onClick = onDownloadOsm,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Md,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    NavBeamButton(
                        label = "Download OSM",
                        icon = NavBeamIcons.Download,
                        onClick = onDownloadOsm,
                        variant = BtnVariant.Primary,
                        size = BtnSize.Md,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NavBeamButton(
                        label = if (isMissingOsmWithGoogleKeyReady) "Switch to Google Maps" else "Add Google API Key",
                        icon = if (isMissingOsmWithGoogleKeyReady) NavBeamIcons.Route else NavBeamIcons.Lock,
                        onClick = onAddGoogleApiKey,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Md,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Preview(name = "Map Setup Required (Light)")
@Composable
private fun RouteMapSetupPlaceholderLightPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        RouteMapSetupPlaceholder(
            providerMode = MapProviderMode.DIRECTIONS,
            hasDownloadedOsmZones = false,
            hasGoogleApiKey = false,
            onDownloadOsm = {},
            onAddGoogleApiKey = {},
        )
    }
}

@Preview(name = "Map Setup Required (Dark)")
@Composable
private fun RouteMapSetupPlaceholderDarkPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Dark) {
        RouteMapSetupPlaceholder(
            providerMode = MapProviderMode.DIRECTIONS,
            hasDownloadedOsmZones = false,
            hasGoogleApiKey = false,
            onDownloadOsm = {},
            onAddGoogleApiKey = {},
        )
    }
}

@Composable
internal fun RouteCastModeBar(
    active: Boolean,
    trackerEnabled: Boolean,
    onCastClick: () -> Unit,
    onToggleTracker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = NavBeamTheme.shapes.pill
    val colorSpec = tween<androidx.compose.ui.graphics.Color>(
        durationMillis = 220,
        easing = FastOutSlowInEasing,
    )
    // Composite translucent theme tints over surf1 so the map and active bar never bleed through.
    val containerBg by animateColorAsState(
        targetValue = if (active) colors.primaryTint.compositeOver(colors.surf1) else colors.surf1,
        animationSpec = colorSpec,
        label = "castBarBg",
    )
    val containerBorder by animateColorAsState(
        targetValue = if (active) colors.primaryTint2.compositeOver(colors.surf1) else colors.line,
        animationSpec = colorSpec,
        label = "castBarBorder",
    )
    val trackBg by animateColorAsState(
        targetValue = when {
            trackerEnabled -> colors.alertTint.compositeOver(colors.surf1)
            active -> colors.surf1
            else -> colors.surf2
        },
        animationSpec = colorSpec,
        label = "trackChipBg",
    )
    val trackBorder by animateColorAsState(
        targetValue = when {
            trackerEnabled -> colors.alert.copy(alpha = 0.35f)
            active -> colors.line2
            else -> colors.line
        },
        animationSpec = colorSpec,
        label = "trackChipBorder",
    )
    val trackDot by animateColorAsState(
        targetValue = if (trackerEnabled) colors.alert else colors.line3,
        animationSpec = colorSpec,
        label = "trackChipDot",
    )
    val trackText by animateColorAsState(
        targetValue = if (trackerEnabled) colors.alert else colors.textMid,
        animationSpec = colorSpec,
        label = "trackChipText",
    )
    val trackDotScale by animateFloatAsState(
        targetValue = if (trackerEnabled) 1.15f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "trackDotScale",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(IntrinsicSize.Min)
            .heightIn(min = 48.dp)
            .shadow(
                elevation = 4.dp,
                shape = shape,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(shape)
            .background(containerBg)
            .border(1.dp, containerBorder, shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxHeight()
                .clickable(role = Role.Button, onClick = onCastClick)
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        ) {
            AnimatedContent(
                targetState = active,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.8f, animationSpec = tween(200, easing = FastOutSlowInEasing)))
                        .togetherWith(
                            fadeOut(tween(120)) + scaleOut(targetScale = 0.8f, animationSpec = tween(150, easing = FastOutSlowInEasing)),
                        )
                },
                label = "castIconTransition",
            ) { isActive ->
                Icon(
                    imageVector = if (isActive) NavBeamIcons.CastConnected else NavBeamIcons.Cast,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            // Animate width on the label slot so the outer pill chrome and Track chip move together without clipping.
            AnimatedContent(
                targetState = freeMapCastButtonLabel(active = active, trackerEnabled = trackerEnabled),
                contentAlignment = Alignment.CenterStart,
                transitionSpec = {
                    fadeIn(tween(180, delayMillis = 40, easing = FastOutSlowInEasing))
                        .togetherWith(fadeOut(tween(120, easing = FastOutSlowInEasing)))
                        .using(
                            SizeTransform(clip = true) { _, _ ->
                                tween(durationMillis = 260, easing = FastOutSlowInEasing)
                            },
                        )
                },
                label = "castLabelTransition",
            ) { label ->
                Text(
                    text = label,
                    color = colors.textHi,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxHeight()
                .toggleable(
                    value = trackerEnabled,
                    role = Role.Switch,
                    onValueChange = { onToggleTracker() },
                )
                .padding(start = 2.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .clip(shape)
                    .background(trackBg)
                    .border(1.dp, trackBorder, shape)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer {
                            scaleX = trackDotScale
                            scaleY = trackDotScale
                        }
                        .clip(CircleShape)
                        .background(trackDot),
                )
                Text(
                    text = "Track",
                    color = trackText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    maxLines = 1,
                )
            }
        }
    }
}

@Preview(name = "Free Map Cast Bar (Light)")
@Composable
private fun RouteFreeMapCastButtonLightPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .statusBarsPadding()
                .padding(16.dp),
        ) {
            RouteCastModeBar(active = false, trackerEnabled = false, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = false, trackerEnabled = true, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = true, trackerEnabled = false, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = true, trackerEnabled = true, onCastClick = {}, onToggleTracker = {})
        }
    }
}

@Preview(name = "Free Map Cast Bar (Dark)")
@Composable
private fun RouteFreeMapCastButtonDarkPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Dark) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .statusBarsPadding()
                .padding(16.dp),
        ) {
            RouteCastModeBar(active = false, trackerEnabled = false, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = false, trackerEnabled = true, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = true, trackerEnabled = false, onCastClick = {}, onToggleTracker = {})
            RouteCastModeBar(active = true, trackerEnabled = true, onCastClick = {}, onToggleTracker = {})
        }
    }
}

internal fun freeMapCastButtonLabel(active: Boolean, trackerEnabled: Boolean): String = when {
    active && trackerEnabled -> "Tracking Ride"
    active -> "Casting Map"
    trackerEnabled -> "Cast & Track"
    else -> "Cast Map"
}

internal enum class RouteCastMode {
    DESTINATION,
    FREE_MAP,
}

internal fun isFreeMapCastStreaming(
    stage: ConnStage,
    destinationName: String?,
    hasRoute: Boolean,
): Boolean = stage == ConnStage.STREAMING && destinationName == null && !hasRoute

internal fun shouldShowFreeMapCastButton(
    hasDestination: Boolean,
    hasClearance: Boolean = true,
): Boolean = !hasDestination && hasClearance

internal fun shouldShowFloatingTravelModeToggle(
    providerMode: MapProviderMode,
    activeApiKey: String,
): Boolean = !providerMode.requiresGoogleKey || activeApiKey.isNotBlank()

internal fun shouldExpandRouteSheet(
    hasDestination: Boolean,
    showQuickSettings: Boolean,
    isSearchingStop: Boolean = false,
): Boolean = hasDestination && !showQuickSettings && !isSearchingStop
