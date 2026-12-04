package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.dash.render.PrefetchProgress
import io.github.saltmango.navbeam.nav.data.SavedLocation
import io.github.saltmango.navbeam.nav.offline.IndiaZone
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
    onOpenOfflineZones: (IndiaZone?) -> Unit = {},
    onSentToDash: (String) -> Unit,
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

    val ctx = LocalContext.current

    var sent by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var showMissingProfileDialog by remember { mutableStateOf(false) }
    var showLoadProfileModal by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavedLocation?>(null) }
    var showQuickSettings by remember { mutableStateOf(false) }
    var showMapProviderSheet by remember { mutableStateOf(false) }

    val scaffoldState = rememberBottomSheetScaffoldState(
        bottomSheetState = rememberStandardBottomSheetState(
            initialValue = if (dest != null) SheetValue.Expanded else SheetValue.PartiallyExpanded,
            skipHiddenState = true,
        )
    )

    LaunchedEffect(dest) {
        if (dest != null) {
            scaffoldState.bottomSheetState.expand()
        } else {
            scaffoldState.bottomSheetState.partialExpand()
        }
    }

    val currentRouteColor = remember(menuUi.routeColorName, menuUi.customRouteColorHex) {
        resolveRouteColor(menuUi.routeColorName, menuUi.customRouteColorHex, colors.routeFallback)
    }
    val activeApiKey = when (menuUi.mapProviderMode) {
        MapProviderMode.DIRECTIONS -> menuUi.directionsApiKey
        MapProviderMode.ROUTES -> menuUi.routesApiKey
        MapProviderMode.OSM -> ""
    }

    LaunchedEffect(Unit) {
        menuViewModel.refreshState()
        routeViewModel.onMapProviderModeChanged()
    }

    LaunchedEffect(menuUi.mapProviderMode, menuUi.hasRequiredMapsKey, activeApiKey) {
        routeViewModel.onMapProviderModeChanged()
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
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                menuViewModel.refreshState()
                routeViewModel.onMapProviderModeChanged()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val navPermissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
    }
    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    var pendingStartNav by remember { mutableStateOf(false) }

    val navPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { perms ->
        val granted = perms.values.any { it }
        if (granted && pendingStartNav) {
            pendingStartNav = false
            sent = true
        }
    }

    LaunchedEffect(sent) {
        if (sent) {
            dashViewModel.setDestination(
                name = destName,
                lat = routeState.destination?.lat,
                lng = routeState.destination?.lng,
                stops = routeState.stops.mapNotNull { it.location },
            )
            if (dashUi.stage == ConnStage.CONNECTED) {
                dashViewModel.startProjection()
            } else if (dashUi.stage != ConnStage.STREAMING) {
                dashViewModel.connect(autoStartProj = true)
            }
        }
    }

    LaunchedEffect(sent, dashUi.stage) {
        if (dashUi.stage == ConnStage.STREAMING && sent) {
            onSentToDash(destName)
            sent = false
        }
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission()) {
            pendingStartNav = false
            navPermLauncher.launch(navPermissions)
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
                    mapProviderMode = menuUi.mapProviderMode,
                    sending = sent,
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
                        if (!activeProfile.isConfigured) {
                            showMissingProfileDialog = true
                        } else if (hasLocationPermission()) {
                            if (!appViewModel.areLocationProvidersEnabled()) {
                                Toast.makeText(
                                    ctx,
                                    "Please enable Location Services/GPS in settings.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            } else if (dashUi.stage == ConnStage.STREAMING) {
                                onSentToDash(destName)
                            } else {
                                sent = true
                            }
                        } else {
                            pendingStartNav = true
                            navPermLauncher.launch(navPermissions)
                        }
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
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.surf1),
            ) {
                val isRedirecting = dashUi.stage == ConnStage.STREAMING && routeState.destination != null
                val showGoogleMap = menuUi.mapProviderMode.requiresGoogleKey && menuUi.hasRequiredMapsKey
                val mapViewportPadding = with(density) {
                    PaddingValues(
                        top = topOverlayHeightPx.toDp(),
                        bottom = settledBottomOverlapPx.toDp(),
                    )
                }
                if (showGoogleMap && !sent && !isRedirecting) {
                    key(menuUi.mapProviderMode, activeApiKey) {
                        NavBeamMap(
                            riderLat = null,
                            riderLng = null,
                            dest = dest?.let { it.lat to it.lng },
                            stops = routeState.stops.mapNotNull { it.location },
                            routePoints = routeState.route?.geometry.orEmpty(),
                            hasLocationPermission = hasLocationPermission(),
                            fitRoute = true,
                            routeColor = currentRouteColor,
                            routeWidth = menuUi.routeLineWidth,
                            onRequestCurrentLocation = appViewModel::requestCurrentLocation,
                            onMapClick = { latLng ->
                                routeViewModel.selectLocationFromMap(latLng.latitude, latLng.longitude)
                            },
                            bottomOverlayOffsetPx = sheetBottomOverlapPx,
                            viewportPadding = mapViewportPadding,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    if (sent || isRedirecting) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.surf1),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = colors.primary)
                        }
                    } else if (menuUi.mapProviderMode == MapProviderMode.OSM) {
                        val zoneMapFiles = remember(routeState.downloadedZones) {
                            routeViewModel.mapFilesFor(routeState.downloadedZones)
                        }
                        OsmOfflineMapPanel(
                            downloadedZones = routeState.downloadedZones,
                            zoneMapFiles = zoneMapFiles,
                            dest = dest?.let { it.lat to it.lng },
                            stops = routeState.stops.mapNotNull { it.location },
                            routePoints = routeState.route?.geometry.orEmpty(),
                            hasLocationPermission = hasLocationPermission(),
                            routeColor = currentRouteColor,
                            routeWidth = menuUi.routeLineWidth,
                            zoneCoverageIssue = routeState.zoneCoverageIssue,
                            onRequestCurrentLocation = appViewModel::requestCurrentLocation,
                            onMapClick = { lat, lng ->
                                routeViewModel.selectLocationFromMap(lat, lng)
                            },
                            onOpenOfflineZones = onOpenOfflineZones,
                            bottomOverlayOffsetPx = sheetBottomOverlapPx,
                            topOverlayOverlapPx = topOverlayHeightPx,
                            settledBottomOverlapPx = settledBottomOverlapPx,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.surf1),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(24.dp),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.LocationPin,
                                    contentDescription = null,
                                    tint = colors.alert,
                                    modifier = Modifier.size(32.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "${menuUi.mapProviderMode.displayName} Key Required",
                                    color = colors.textHi,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Add your ${menuUi.mapProviderMode.displayName} key to search places, view the map, and calculate routes.",
                                    color = colors.textLo,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    fontFamily = GeistFamily,
                                )
                                Spacer(Modifier.height(14.dp))
                                NavBeamButton(
                                    label = "Add ${menuUi.mapProviderMode.displayName} Key",
                                    icon = NavBeamIcons.Lock,
                                    onClick = { showMapProviderSheet = true },
                                    variant = BtnVariant.Primary,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                    }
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
                showNavModeControl = true,
                onNavModeChange = dashViewModel::setNavMode,
                onToggleHeadingUp = dashViewModel::toggleHeadingUp,
                onStreamQualityChange = dashViewModel::setStreamQuality,
                onRouteColorSelect = menuViewModel::setRouteColor,
                onCustomRouteColorSave = menuViewModel::setCustomRouteColor,
                onRouteLineWidthChange = menuViewModel::setRouteLineWidth,
                onKeepAwakeChange = menuViewModel::setKeepAwake,
                onDismiss = { showQuickSettings = false },
            )
        }

        if (showMapProviderSheet) {
            RouteMapProviderBottomSheet(
                selectedMode = menuUi.mapProviderMode,
                hasDirectionsKey = menuUi.directionsApiKey.isNotBlank(),
                hasRoutesKey = menuUi.routesApiKey.isNotBlank(),
                downloadedZoneCount = routeState.downloadedZones.size,
                verifyingMode = menuUi.apiKeyVerifyingMode,
                verifyError = menuUi.apiKeyVerifyError,
                onSelectMode = { mode ->
                    menuViewModel.setMapProviderMode(mode)
                    routeViewModel.onMapProviderModeChanged()
                },
                onVerifyAndSaveKey = { mode, key ->
                    menuViewModel.verifyAndSaveApiKey(mode, key) {
                        routeViewModel.onMapProviderModeChanged()
                        showMapProviderSheet = false
                    }
                },
                onClearKey = { mode ->
                    menuViewModel.saveApiKey(mode, "", alsoSelectMode = false)
                    routeViewModel.onMapProviderModeChanged()
                },
                onOpenOfflineZones = {
                    menuViewModel.clearApiKeyVerifyError()
                    showMapProviderSheet = false
                    onOpenOfflineZones(null)
                },
                onClearVerifyError = menuViewModel::clearApiKeyVerifyError,
                onDismiss = {
                    menuViewModel.clearApiKeyVerifyError()
                    showMapProviderSheet = false
                },
            )
        }

        if (sent && dashUi.stage != ConnStage.STREAMING) {
            RouteConnectingOverlay(
                dashUi = dashUi,
                hasConfiguredProfile = activeProfile.isConfigured,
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
            )
        }

        if (showMissingProfileDialog) {
            AlertDialog(
                onDismissRequest = { showMissingProfileDialog = false },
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
                            showMissingProfileDialog = false
                            showLoadProfileModal = true
                        },
                    ) {
                        Text("Load Profile", color = colors.primary, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showMissingProfileDialog = false }) {
                        Text("Cancel", color = colors.textMid)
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
