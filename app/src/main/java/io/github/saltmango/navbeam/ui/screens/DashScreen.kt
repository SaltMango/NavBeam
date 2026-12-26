package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.maps.JourneyMapMath
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.GpsStatus
import io.github.saltmango.navbeam.viewmodel.MenuViewModel
import io.github.saltmango.navbeam.viewmodel.RouteViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DashScreen(
    vm: DashViewModel,
    appViewModel: AppViewModel,
    menuViewModel: MenuViewModel,
    routeViewModel: RouteViewModel,
    onBack: (() -> Unit)? = null,
    onStopNavigation: (() -> Unit)? = null,
) {
    val ui by vm.ui.collectAsState()
    val previewFrame by vm.previewFrame.collectAsStateWithLifecycle()
    val activeProfile by appViewModel.activeProfile.collectAsState()
    val menuUi by menuViewModel.uiState.collectAsState()
    val mapSystem by routeViewModel.activeMapSystem.collectAsState()
    val context = LocalContext.current
    val colors = NavBeamTheme.colors

    val effectiveDisplayShape = if (ui.isPreviewMode && !activeProfile.isConfigured) {
        DisplayShape.CIRCLE
    } else {
        activeProfile.display.shape
    }
    val effectiveDisplayWidth = if (ui.isPreviewMode && !activeProfile.isConfigured) 526 else activeProfile.display.width
    val effectiveDisplayHeight = if (ui.isPreviewMode && !activeProfile.isConfigured) 300 else activeProfile.display.height
    val isCircle = effectiveDisplayShape == DisplayShape.CIRCLE

    var showQuickSettings by remember { mutableStateOf(false) }
    var showRawFrame by remember { mutableStateOf(false) }
    var previewIncomingCall by remember { mutableStateOf(false) }
    var clockText by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(30_000L)
        }
    }

    val currentRouteColor = remember(menuUi.routeColorName, menuUi.customRouteColorHex) {
        resolveRouteColor(menuUi.routeColorName, menuUi.customRouteColorHex, colors.routeFallback)
    }

    LaunchedEffect(Unit) {
        menuViewModel.refreshState()
        appViewModel.refreshSystemReadiness()
    }

    val essentialPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()
    }
    val requestedPermissions = remember {
        buildList {
            addAll(essentialPermissions)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    fun hasEssentialPermissions() = essentialPermissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel.refreshSystemReadiness()
        vm.connect()
    }

    fun connectWithBackgroundCheck() {
        val intent = appViewModel.consumeBatteryExemptionPromptIfNeeded()
        if (intent != null) {
            val launched = runCatching { batteryLauncher.launch(intent) }.isSuccess
            if (!launched) vm.connect()
        } else {
            vm.connect()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val essentialOk = essentialPermissions.all { results[it] == true }
        if (essentialOk) connectWithBackgroundCheck()
    }

    val adjustMode = ui.adjustMode

    val streaming = ui.stage == ConnStage.STREAMING
    val uiState = rememberUpdatedState(ui)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appViewModel.refreshSystemReadiness()
                menuViewModel.refreshState()
                if (uiState.value.needsWifiOn && appViewModel.isWifiEnabled() && hasEssentialPermissions()) {
                    vm.connect()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            NavBeamScreenHeader(
                title = "Dash View",
                onBack = onBack,
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (streaming && ui.gpsStatus != GpsStatus.GOOD) {
                            NavBeamChip(
                                if (ui.gpsStatus == GpsStatus.LOST) "GPS lost" else "GPS weak",
                                if (ui.gpsStatus == GpsStatus.LOST) ChipTone.Alert else ChipTone.Warn,
                            )
                        }
                        if (streaming && ui.thermal != "OK") {
                            NavBeamChip(ui.thermal, if (ui.thermal == "Warm") ChipTone.Warn else ChipTone.Alert)
                        }
                        if (streaming && ui.isTrackingJourney) {
                            val (distNum, distUnit) = JourneyMapMath.formatDistance(ui.trackedDistanceM, menuUi.units)
                            NavBeamChip("REC $distNum $distUnit", ChipTone.Alert, dot = true)
                        }
                        when (ui.stage) {
                            ConnStage.STREAMING -> if (ui.isPreviewMode) {
                                NavBeamChip("PREVIEW", ChipTone.Warn, dot = true)
                            } else {
                                NavBeamChip("LIVE", ChipTone.Primary, dot = true)
                            }
                            ConnStage.WIFI, ConnStage.AUTH -> NavBeamChip("Connecting…", ChipTone.Neutral)
                            ConnStage.OFFLINE -> NavBeamChip("Offline", ChipTone.Off)
                            else -> {}
                        }
                        IconButton(onClick = { showQuickSettings = true }) {
                            Icon(
                                imageVector = NavBeamIcons.Gear,
                                contentDescription = "Dash settings",
                                tint = colors.textMid,
                            )
                        }
                    }
                },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            ) {
                if (!streaming) {
                    NavBeamCard(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                        glow = ui.stage == ConnStage.WIFI || ui.stage == ConnStage.AUTH,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        when {
                                            ui.stage == ConnStage.STREAMING -> "Streaming Live Map"
                                            ui.stage == ConnStage.CONNECTED -> "Motorcycle Connected"
                                            ui.stage == ConnStage.WIFI || ui.stage == ConnStage.AUTH -> if (ui.ssid.isNotBlank()) "Joining ${ui.ssid}…" else "Finding dash…"
                                            ui.stage == ConnStage.ERROR -> "Connection Failed"
                                            else -> "Connect to Display"
                                        },
                                        color = colors.textHi,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = GeistFamily,
                                    )
                                    if (!ui.errorMessage.isNullOrBlank()) {
                                        Text(
                                            text = ui.errorMessage!!,
                                            color = if (ui.stage == ConnStage.ERROR) colors.alert else colors.warn,
                                            fontSize = 11.5.sp,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                                if (ui.stage == ConnStage.OFFLINE || ui.stage == ConnStage.ERROR) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (BuildConfig.DEBUG) {
                                            NavBeamButton(
                                                label = "Preview",
                                                onClick = { vm.startLocalPreview() },
                                                variant = BtnVariant.Secondary,
                                                size = BtnSize.Sm,
                                                enabled = !ui.aaActive,
                                            )
                                        }
                                        NavBeamButton(
                                            label = "Connect",
                                            onClick = {
                                                if (!appViewModel.isWifiEnabled()) {
                                                    vm.connect()
                                                    runCatching { context.startActivity(appViewModel.wifiPanelIntent()) }
                                                } else if (hasEssentialPermissions()) {
                                                    connectWithBackgroundCheck()
                                                } else {
                                                    permissionLauncher.launch(requestedPermissions)
                                                }
                                            },
                                            icon = NavBeamIcons.Wifi,
                                            variant = BtnVariant.Primary,
                                            size = BtnSize.Sm,
                                        )
                                    }
                                } else if (ui.stage == ConnStage.CONNECTED) {
                                    NavBeamButton(
                                        label = if (ui.aaActive) "Stop AA First" else "Start",
                                        onClick = { vm.startProjection() },
                                        icon = NavBeamIcons.Navi,
                                        variant = BtnVariant.Primary,
                                        size = BtnSize.Sm,
                                        enabled = !ui.aaActive,
                                    )
                                } else {
                                    NavBeamButton(
                                        "Cancel",
                                        onClick = { vm.disconnect() },
                                        variant = BtnVariant.Ghost,
                                        size = BtnSize.Sm,
                                    )
                                }
                            }
                            if (ui.aaActive) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(NavBeamTheme.shapes.tile)
                                        .background(colors.warnTint)
                                        .border(1.dp, colors.warn.copy(alpha = 0.35f), NavBeamTheme.shapes.tile)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.ErrorOutline,
                                        contentDescription = null,
                                        tint = colors.warn,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Android Auto is active. Stop Android Auto before starting Map Stream.",
                                        color = colors.textHi,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    NavBeamButton(
                                        label = "Stop AA",
                                        onClick = { vm.stopAa() },
                                        variant = BtnVariant.Danger,
                                        size = BtnSize.Sm,
                                    )
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (ui.maneuver != null && (!isCircle || showRawFrame)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surf1.copy(alpha = 0.92f))
                                .border(1.dp, colors.line, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Icon(
                                NavBeamIcons.Navi,
                                null,
                                tint = if (ui.offRoute) colors.warn else colors.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (ui.offRoute) "Rerouting…" else (ui.maneuver ?: ""),
                                color = colors.textHi,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                    }

                    DashClusterPreview(
                        displayShape = effectiveDisplayShape,
                        displayWidth = effectiveDisplayWidth,
                        displayHeight = effectiveDisplayHeight,
                        stage = ui.stage,
                        gpsStatus = ui.gpsStatus,
                        thermal = ui.thermal,
                        mapZoom = ui.mapZoom,
                        maneuver = if (ui.offRoute) "Rerouting…" else ui.maneuver,
                        remainingKm = ui.remainingKm,
                        nextTurnDistanceM = ui.nextTurnDistanceM,
                        clockText = clockText,
                        showRawFrame = showRawFrame,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                    ) {
                        if (ui.navMode == "Arrow") {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(24.dp),
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.Navi,
                                        contentDescription = null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(56.dp),
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    ui.nextTurnDistanceM?.let { dist ->
                                        val formatted = if (dist < 1000) "${dist.toInt()} m" else "%.1f km".format(dist / 1000.0)
                                        Text(
                                            text = formatted,
                                            color = Color.White,
                                            fontSize = 28.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = GeistMonoFamily,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    Text(
                                        text = ui.maneuver ?: "Follow route",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                    )
                                }
                            }
                        } else if (streaming && previewFrame != null) {
                            val previewBitmap = previewFrame!!
                            val imageBitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() }
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = "Live dash stream preview",
                                contentScale = if (isCircle && !showRawFrame) ContentScale.Crop else ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (streaming) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Preparing view…", color = Color(0xFF94A3B8), fontSize = 12.sp, fontFamily = GeistMonoFamily)
                            }
                        } else if (menuUi.hasRequiredMapsKey) {
                            val currentOsmTheme = OsmMapTheme.resolve(
                                menuUi.osmMapTheme,
                                menuUi.dashStyle.resolve(isSystemInDarkTheme()),
                            )
                            NavBeamMap(
                                system = mapSystem,
                                configKey = menuUi.activeApiKey,
                                preview = MapPreview(
                                    riderLat = ui.riderLat,
                                    riderLng = ui.riderLng,
                                    dest = ui.destLatLng,
                                    routePoints = ui.routePoints,
                                    hasLocationPermission = hasEssentialPermissions(),
                                    routeColor = currentRouteColor,
                                    routeWidth = menuUi.routeLineWidth,
                                    routeAnimated = menuUi.routeLineAnimated,
                                    osmMapTheme = currentOsmTheme,
                                    onRequestCurrentLocation = appViewModel::requestCurrentLocation,
                                    zoomOverride = ui.mapZoom,
                                    panOffsetXPx = ui.panX,
                                    panOffsetYPx = ui.panY,
                                    showRecenterButton = false,
                                    showAttribution = false,
                                ),
                                modifier = Modifier.fillMaxSize(),
                            )
                            val isOsmMap = mapSystem.capabilities.osmAttribution != null
                            val previewSpeedText = if (menuUi.showGpsSpeedOnDash) {
                                JourneyMapMath.formatSpeed((ui.gpsSpeedMps ?: 0f).toDouble(), menuUi.units)
                            } else {
                                null
                            }
                            val previewFuelText = if (menuUi.showFuelRangeOnDash) {
                                if (menuUi.units.equals("Miles", ignoreCase = true)) "149 mi" else "240 km"
                            } else {
                                null
                            }
                            val previewEtaPrimary = ui.etaMinutes?.let { "$it min" }
                            val previewEtaSecondary = listOfNotNull(
                                ui.remainingKm?.let { km ->
                                    if (km >= 10) "%.0f km".format(km) else "%.1f km".format(km)
                                },
                                ui.etaArrival,
                            ).joinToString(" · ").takeIf { it.isNotBlank() }
                            val previewIsDarkMap = if (isOsmMap) {
                                OsmMapTheme.resolve(
                                    menuUi.osmMapTheme,
                                    menuUi.dashStyle.resolve(isSystemInDarkTheme()),
                                ).isDark
                            } else {
                                menuUi.dashStyle.resolve(isSystemInDarkTheme()) == io.github.saltmango.navbeam.core.map.DashMapStyle.Night
                            }
                            DashHudPreviewOverlay(
                                isOsm = isOsmMap,
                                isCircle = isCircle,
                                gpsStatus = ui.gpsStatus,
                                maneuver = if (ui.offRoute) "Rerouting…" else ui.maneuver,
                                etaPrimary = previewEtaPrimary,
                                etaSecondary = previewEtaSecondary,
                                speedText = previewSpeedText,
                                fuelRangeText = previewFuelText,
                                incomingCallCaller = if (previewIncomingCall) "Alex" else null,
                                isDarkMap = previewIsDarkMap,
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Waiting for map…",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontFamily = GeistMonoFamily,
                                )
                            }
                        }
                    }

                    if (isCircle) {
                        ClusterMaskToggle(
                            showRawFrame = showRawFrame,
                            onSelectRaw = { showRawFrame = it },
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }

                    if (ui.navMode == "Map") {
                        DashOverlayTogglesRow(
                            showSpeed = menuUi.showGpsSpeedOnDash,
                            onToggleSpeed = { menuViewModel.setShowGpsSpeedOnDash(!menuUi.showGpsSpeedOnDash) },
                            showFuel = menuUi.showFuelRangeOnDash,
                            onToggleFuel = { menuViewModel.setShowFuelRangeOnDash(!menuUi.showFuelRangeOnDash) },
                            showCallPreview = if (!streaming) previewIncomingCall else null,
                            onToggleCallPreview = if (!streaming) {
                                { previewIncomingCall = !previewIncomingCall }
                            } else {
                                null
                            },
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }

                    if (ui.remainingKm != null || ui.etaMinutes != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ui.remainingKm?.let { km ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surf1.copy(alpha = 0.92f))
                                        .border(1.dp, colors.line, CircleShape)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(NavBeamIcons.Navi, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (km >= 10) "%.0f".format(km) else "%.1f".format(km),
                                        color = colors.textHi,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistMonoFamily,
                                    )
                                    Text(" km", color = colors.textLo, fontSize = 10.sp, fontFamily = GeistMonoFamily)
                                }
                            }
                            if (ui.etaMinutes != null || ui.etaArrival != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surf1.copy(alpha = 0.92f))
                                        .border(1.dp, colors.line, CircleShape)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(NavBeamIcons.Clock, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    ui.etaMinutes?.let { min ->
                                        Text(min.toString(), color = colors.textHi, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily)
                                        Text(" min", color = colors.textLo, fontSize = 10.sp, fontFamily = GeistMonoFamily)
                                    }
                                    if (ui.etaMinutes != null && ui.etaArrival != null) {
                                        Text(" • ", color = colors.line, fontSize = 12.sp)
                                    }
                                    ui.etaArrival?.let { arrival ->
                                        Text(arrival, color = colors.textHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = GeistMonoFamily)
                                    }
                                }
                            }
                        }
                    }

                    if (ui.hasRoute || ui.destinationName != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            NavBeamProgressBar(
                                progress = if (ui.recalculating || ui.offRoute) null else ui.routeProgressFraction,
                                height = 4.dp,
                                color = if (ui.offRoute || ui.recalculating) colors.warn else colors.primary,
                                modifier = Modifier.weight(1f),
                            )
                            val pctText = when {
                                ui.arrived -> "100%"
                                ui.recalculating || ui.offRoute -> "Reroute"
                                ui.routeProgressFraction != null ->
                                    "${(ui.routeProgressFraction!! * 100f).roundToInt().coerceIn(0, 100)}%"
                                else -> "…"
                            }
                            Text(
                                text = pctText,
                                color = colors.textLo,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistMonoFamily,
                            )
                        }
                    }
                }

                if (ui.navMode == "Map") {
                    DashMapControlsCard(
                        panX = ui.panX.roundToInt(),
                        panY = ui.panY.roundToInt(),
                        mapZoom = ui.mapZoom,
                        panEnabled = adjustMode,
                        onPanBy = { dx, dy -> vm.nudgePanOffset(dx.toFloat(), dy.toFloat()) },
                        onZoomOut = vm::zoomOut,
                        onZoomIn = vm::zoomIn,
                        onRecenter = vm::resetPanOffset,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                    )
                }
            }

            if (streaming) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bg0)
                        .border(1.dp, colors.line, RectangleShape)
                        .padding(16.dp),
                ) {
                    NavBeamButton(
                        when {
                            ui.isPreviewMode && ui.isTrackingJourney -> "Stop Preview & Save"
                            ui.isPreviewMode -> "Stop Preview"
                            ui.isTrackingJourney -> "Stop & Save Map"
                            else -> "Stop Navigation"
                        },
                        onClick = {
                            if (ui.isPreviewMode) {
                                vm.stopProjection()
                            } else {
                                vm.stopProjection()
                                vm.exitNavigation()
                                onStopNavigation?.invoke()
                            }
                        },
                        icon = NavBeamIcons.Power,
                        variant = BtnVariant.Danger,
                        size = BtnSize.Lg,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showQuickSettings) {
        QuickRideSettingsSheet(
            navMode = ui.navMode,
            headingUp = ui.headingUp,
            streamQuality = ui.streamQuality,
            keepAwake = menuUi.keepAwake,
            routeColorName = menuUi.routeColorName,
            customRouteColorHex = menuUi.customRouteColorHex,
            routeLineWidth = menuUi.routeLineWidth,
            routeLineAnimated = menuUi.routeLineAnimated,
            showNavModeControl = false,
            onToggleHeadingUp = vm::toggleHeadingUp,
            onStreamQualityChange = vm::setStreamQuality,
            onRouteColorSelect = menuViewModel::setRouteColor,
            onCustomRouteColorSave = menuViewModel::setCustomRouteColor,
            onRouteLineWidthChange = menuViewModel::setRouteLineWidth,
            onRouteLineAnimatedChange = menuViewModel::setRouteLineAnimated,
            onKeepAwakeChange = menuViewModel::setKeepAwake,
            onDismiss = { showQuickSettings = false },
        )
    }
}

private const val PAN_STEP_FINE = 1
private const val PAN_STEP_COARSE = 10

@Composable
private fun DashMapControlsCard(
    panX: Int,
    panY: Int,
    mapZoom: Int,
    panEnabled: Boolean,
    onPanBy: (dx: Int, dy: Int) -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    NavBeamCard(modifier = modifier, padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PanStepperRow(
                axisLabel = "Pan X",
                value = panX,
                enabled = panEnabled,
                onStep = { dx -> onPanBy(dx, 0) },
            )
            PanStepperRow(
                axisLabel = "Pan Y",
                value = panY,
                enabled = panEnabled,
                onStep = { dy -> onPanBy(0, dy) },
            )
            NavBeamDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NavBeamIconButton(
                        icon = NavBeamIcons.Minus,
                        onClick = onZoomOut,
                        size = 40.dp,
                        contentDescription = "Zoom out",
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.widthIn(min = 38.dp),
                    ) {
                        Text(
                            text = "z$mapZoom",
                            color = colors.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = GeistMonoFamily,
                        )
                        NavBeamEyebrow("ZOOM")
                    }
                    NavBeamIconButton(
                        icon = NavBeamIcons.Plus,
                        onClick = onZoomIn,
                        size = 40.dp,
                        contentDescription = "Zoom in",
                    )
                }
                Spacer(Modifier.weight(1f))
                NavBeamButton(
                    label = "Recenter",
                    onClick = onRecenter,
                    icon = NavBeamIcons.Recenter,
                    variant = BtnVariant.Secondary,
                    size = BtnSize.Sm,
                )
            }
        }
    }
}

@Composable
private fun PanStepperRow(
    axisLabel: String,
    value: Int,
    enabled: Boolean,
    onStep: (Int) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.48f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = axisLabel,
            color = colors.textMid,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
            maxLines = 1,
            modifier = Modifier.width(42.dp),
        )
        PanStepButton(
            text = "−$PAN_STEP_COARSE",
            contentDescription = "$axisLabel minus $PAN_STEP_COARSE",
            enabled = enabled,
            onClick = { onStep(-PAN_STEP_COARSE) },
            modifier = Modifier.width(44.dp),
        )
        PanStepButton(
            text = "−$PAN_STEP_FINE",
            contentDescription = "$axisLabel minus $PAN_STEP_FINE",
            enabled = enabled,
            onClick = { onStep(-PAN_STEP_FINE) },
            modifier = Modifier.width(38.dp),
        )
        Text(
            text = "$value px",
            color = colors.textHi,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        PanStepButton(
            text = "+$PAN_STEP_FINE",
            contentDescription = "$axisLabel plus $PAN_STEP_FINE",
            enabled = enabled,
            onClick = { onStep(PAN_STEP_FINE) },
            modifier = Modifier.width(38.dp),
        )
        PanStepButton(
            text = "+$PAN_STEP_COARSE",
            contentDescription = "$axisLabel plus $PAN_STEP_COARSE",
            enabled = enabled,
            onClick = { onStep(PAN_STEP_COARSE) },
            modifier = Modifier.width(44.dp),
        )
    }
}

@Composable
private fun PanStepButton(
    text: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(colors.surf2)
            .border(1.dp, colors.line, shape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = text,
            color = colors.textHi,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = GeistMonoFamily,
            maxLines = 1,
        )
    }
}

@Preview(name = "Dash Map Controls (Light)", showBackground = true, widthDp = 360)
@Composable
private fun DashMapControlsCardLightPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Light) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            DashMapControlsCard(
                panX = -12,
                panY = 4,
                mapZoom = 16,
                panEnabled = true,
                onPanBy = { _, _ -> },
                onZoomOut = {},
                onZoomIn = {},
                onRecenter = {},
            )
        }
    }
}

@Preview(name = "Dash Map Controls (Dark)", showBackground = true, widthDp = 360)
@Composable
private fun DashMapControlsCardDarkPreview() {
    NavBeamTheme(mode = io.github.saltmango.navbeam.viewmodel.ThemeMode.Dark) {
        Box(
            modifier = Modifier
                .background(NavBeamTheme.colors.bg1)
                .padding(16.dp),
        ) {
            DashMapControlsCard(
                panX = -12,
                panY = 4,
                mapZoom = 16,
                panEnabled = true,
                onPanBy = { _, _ -> },
                onZoomOut = {},
                onZoomIn = {},
                onRecenter = {},
            )
        }
    }
}
