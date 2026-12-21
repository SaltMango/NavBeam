package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaUiState
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.MenuViewModel
import io.github.saltmango.navbeam.viewmodel.ProfileSetupEvent
import io.github.saltmango.navbeam.viewmodel.ProfileSetupViewModel
import io.github.saltmango.navbeam.viewmodel.RidesViewModel
import io.github.saltmango.navbeam.viewmodel.RouteViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    appViewModel: AppViewModel,
    menuViewModel: MenuViewModel,
    profileSetupViewModel: ProfileSetupViewModel,
    routeViewModel: RouteViewModel,
    ridesViewModel: RidesViewModel,
    dashViewModel: DashViewModel,
    aaUi: AaUiState = AaUiState(),
    onStopAa: () -> Unit = {},
    onInstallUpdate: (String) -> Unit = { appViewModel.installStartupUpdate(it) },
    onNavigate: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val colors = NavBeamTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val dashUi by dashViewModel.ui.collectAsState()
    val activeProfile by appViewModel.activeProfile.collectAsState()
    val batteryOk by appViewModel.batteryOptimizationIgnored.collectAsState()
    val menuUi by menuViewModel.uiState.collectAsState()
    val updateState by appViewModel.updateState.collectAsState()
    val currentAppVersion = appViewModel.currentVersionName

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
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel.refreshSystemReadiness()
        dashViewModel.connect()
    }

    val batteryWarningLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel.refreshSystemReadiness()
    }

    fun connectWithBackgroundCheck() {
        val intent = appViewModel.consumeBatteryExemptionPromptIfNeeded()
        if (intent != null) {
            val launched = runCatching { batteryLauncher.launch(intent) }.isSuccess
            if (!launched) dashViewModel.connect()
        } else {
            dashViewModel.connect()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val essentialOk = essentialPermissions.all { results[it] == true }
        if (essentialOk) connectWithBackgroundCheck()
    }

    val saved by routeViewModel.saved.collectAsState()
    val recents by routeViewModel.recents.collectAsState()
    val searchQuery by routeViewModel.searchQuery.collectAsState()
    val predictions by routeViewModel.predictions.collectAsState()
    val searchError by routeViewModel.searchError.collectAsState()
    val routeState by routeViewModel.state.collectAsState()
    val rides by ridesViewModel.rides.collectAsState()

    val status = when {
        dashUi.stage == ConnStage.STREAMING -> Triple("Streaming Live Map", "Active on motorcycle display", colors.primary)
        dashUi.stage == ConnStage.CONNECTED -> Triple("Motorcycle Connected", "Link established", colors.primary)
        dashUi.stage == ConnStage.WIFI || dashUi.stage == ConnStage.AUTH -> Triple("Searching…", "Establishing link to motorcycle", colors.warn)
        dashUi.stage == ConnStage.ERROR -> Triple("Connection Error", dashUi.errorMessage ?: "Check display power & proximity", colors.alert)
        else -> Triple("Offline", "Bike not connected", colors.offline)
    }
    val (statusLabel, statusSub, statusDot) = status

    val isConnected = dashUi.stage == ConnStage.CONNECTED || dashUi.stage == ConnStage.STREAMING
    val isSearching = dashUi.stage == ConnStage.WIFI || dashUi.stage == ConnStage.AUTH
    val isStreaming = dashUi.stage == ConnStage.STREAMING

    val infiniteTransition = rememberInfiniteTransition(label = "dot-pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        1f,
        0.35f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )

    val profileUiState by profileSetupViewModel.uiState.collectAsState()
    val openDocumentMimeTypes = remember { arrayOf("*/*") }
    val profileImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            profileSetupViewModel.importFromUri(uri)
        }
    }

    val mapSystem by routeViewModel.activeMapSystem.collectAsState()
    val activeApiKey = menuUi.activeApiKey

    LaunchedEffect(Unit) {
        menuViewModel.refreshState()
        appViewModel.refreshSystemReadiness()
    }

    LaunchedEffect(menuUi.mapProviderMode, menuUi.hasRequiredMapsKey, activeApiKey) {
        routeViewModel.onMapProviderModeChanged()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(profileSetupViewModel, lifecycleOwner) {
        profileSetupViewModel.events.collect { event ->
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@collect
            }
            when (event) {
                is ProfileSetupEvent.ShowToast -> {
                    Toast.makeText(ctx, event.message, Toast.LENGTH_SHORT).show()
                }
                is ProfileSetupEvent.LaunchIntent -> {
                    runCatching {
                        ctx.startActivity(event.intent)
                    }.onFailure {
                        event.fallbackToast?.let { msg ->
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                is ProfileSetupEvent.Activated -> Unit
            }
        }
    }

    val uiState = rememberUpdatedState(dashUi)
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appViewModel.refreshSystemReadiness()
                menuViewModel.refreshState()
                if (uiState.value.needsWifiOn && appViewModel.isWifiEnabled() && hasEssentialPermissions()) {
                    dashViewModel.connect()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(wordmark = true)

        val aaActivityModel = buildHomeAaActivityModel(aaUi)

        if (!activeProfile.isConfigured) {
            if (aaActivityModel != null) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    HomeAaActivityCard(
                        model = aaActivityModel,
                        onStopAa = onStopAa,
                        onOpenTarget = { onNavigate(aaActivityModel.targetRoute) },
                    )
                }
            }
            NoProfileHomeContent(
                onUploadFile = { profileImportLauncher.launch(openDocumentMimeTypes) },
                onImportUrl = { profileSetupViewModel.openUrlDialog() },
                onPasteJson = { profileSetupViewModel.openPasteDialog() },
                onOpenExternalUrl = { url ->
                    if (!appViewModel.openExternalUrl(url)) {
                        Toast.makeText(ctx, "No browser app found to open link.", Toast.LENGTH_SHORT).show()
                    }
                },
                isImportingFile = profileUiState.isImportingFile,
                isImportingUrl = profileUiState.isImportingUrl,
                importError = profileUiState.importError,
                onDismissImportError = { profileSetupViewModel.dismissImportError() },
                updateState = updateState,
                currentVersion = currentAppVersion,
                onOpenUpdates = appViewModel::openUpdateDialog,
                onDownloadUpdate = { release ->
                    appViewModel.downloadStartupUpdate(release)
                    appViewModel.openUpdateDialog()
                },
                onInstallUpdate = onInstallUpdate,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (aaActivityModel != null) {
                    HomeAaActivityCard(
                        model = aaActivityModel,
                        onStopAa = onStopAa,
                        onOpenTarget = { onNavigate(aaActivityModel.targetRoute) },
                    )
                }
                if (updateState is AppUpdateState.Available ||
                    updateState is AppUpdateState.Downloading ||
                    updateState is AppUpdateState.ReadyToInstall ||
                    updateState is AppUpdateState.Installing
                ) {
                    HomeAppUpdateBanner(
                        state = updateState,
                        currentVersion = currentAppVersion,
                        onOpenDialog = appViewModel::openUpdateDialog,
                        onDownload = { release ->
                            appViewModel.downloadStartupUpdate(release)
                            appViewModel.openUpdateDialog()
                        },
                        onInstall = onInstallUpdate,
                    )
                }
                val activeDest = routeState.destination
                val activeDestName = dashUi.destinationName ?: activeDest?.name
                if (dashUi.stage == ConnStage.STREAMING && activeDestName != null) {
                    NavBeamCard(
                        glow = true,
                        padding = 16.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.primaryTint),
                                ) {
                                    Icon(
                                        imageVector = NavBeamIcons.Navi,
                                        contentDescription = "Active Navigation",
                                        tint = colors.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = if (dashUi.arrived) "ARRIVED" else "ACTIVE GUIDANCE",
                                        color = colors.primary,
                                        style = NavBeamTheme.typography.badge,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = activeDestName.ifBlank { "Dropped Pin" },
                                        color = colors.textHi,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                NavBeamBadge(label = "LIVE", tone = ChipTone.Primary)
                            }

                            val distText = dashUi.remainingKm?.let { km ->
                                if (km < 1.0) "${((km * 1000.0).roundToInt() / 10) * 10} m left"
                                else "%.1f km left".format(Locale.US, km)
                            } ?: routeState.distanceText
                            val etaMinText = dashUi.etaMinutes?.let { min ->
                                if (min <= 0) "<1 min" else "$min min"
                            } ?: routeState.durationText
                            val arrivalText = (dashUi.etaArrival ?: routeState.etaText)?.let { "ETA $it" }

                            val metrics = listOfNotNull(
                                distText,
                                etaMinText,
                                arrivalText,
                            ).joinToString("  ·  ")

                            val maneuverText = when {
                                dashUi.arrived -> "Arrived at destination"
                                dashUi.recalculating || dashUi.offRoute -> "Rerouting…"
                                !dashUi.maneuver.isNullOrBlank() -> dashUi.maneuver
                                else -> null
                            }

                            if (metrics.isNotEmpty() || maneuverText != null) {
                                Spacer(Modifier.height(12.dp))
                                NavBeamDivider()
                                Spacer(Modifier.height(10.dp))
                                if (maneuverText != null) {
                                    Text(
                                        text = maneuverText,
                                        color = if (dashUi.offRoute || dashUi.recalculating) colors.warn else colors.primary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = GeistFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (metrics.isNotEmpty()) Spacer(Modifier.height(4.dp))
                                }
                                if (metrics.isNotEmpty()) {
                                    Text(
                                        text = metrics,
                                        color = colors.textHi,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = GeistFamily,
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                NavBeamProgressBar(
                                    progress = if (dashUi.recalculating || dashUi.offRoute) null else dashUi.routeProgressFraction,
                                    height = 5.dp,
                                    color = if (dashUi.offRoute || dashUi.recalculating) colors.warn else colors.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                val progressLabel = when {
                                    dashUi.arrived -> "100%"
                                    dashUi.recalculating || dashUi.offRoute -> "Reroute"
                                    dashUi.routeProgressFraction != null ->
                                        "${(dashUi.routeProgressFraction!! * 100f).roundToInt().coerceIn(0, 100)}%"
                                    else -> "…"
                                }
                                Text(
                                    text = progressLabel,
                                    color = colors.textLo,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistMonoFamily,
                                )
                            }

                            Spacer(Modifier.height(16.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                NavBeamButton(
                                    label = "Stop Navigation",
                                    onClick = {
                                        dashViewModel.stopProjection()
                                        dashViewModel.exitNavigation()
                                        routeViewModel.clear()
                                    },
                                    variant = BtnVariant.Danger,
                                    size = BtnSize.Sm,
                                    modifier = Modifier.weight(1f),
                                )
                                NavBeamButton(
                                    label = "Resume View",
                                    onClick = { onNavigate("dash") },
                                    icon = NavBeamIcons.Navi,
                                    variant = BtnVariant.Primary,
                                    size = BtnSize.Sm,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                val isOsmMissingZones = mapSystem.capabilities.requiresOfflineZones && menuUi.downloadedZones.isEmpty()
                if (isOsmMissingZones) {
                    NavBeamCard(
                        glow = true,
                        padding = 14.dp,
                        onClick = { onNavigate("offline_maps") },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.alertTint),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.Download,
                                    contentDescription = "Map Setup Warning",
                                    tint = colors.alert,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "OFFLINE MAP ZONE REQUIRED",
                                    color = colors.alert,
                                    style = NavBeamTheme.typography.badge,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "No offline map zone downloaded yet. Tap to download a zone.",
                                    color = colors.textHi,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                            }
                            Icon(
                                imageVector = NavBeamIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.textLo,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                if (!batteryOk) {
                    NavBeamCard(
                        glow = true,
                        padding = 14.dp,
                        onClick = {
                            val launched = runCatching {
                                batteryWarningLauncher.launch(appViewModel.batteryExemptionIntent())
                            }.isSuccess
                            if (!launched) {
                                runCatching { ctx.startActivity(appViewModel.appSettingsIntent()) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.warnTint),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.Zap,
                                    contentDescription = "Battery Optimization Warning",
                                    tint = colors.warn,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "BATTERY OPTIMIZATION ACTIVE",
                                    color = colors.warn,
                                    style = NavBeamTheme.typography.badge,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "The OS may kill navigation streaming when screen is off. Tap to allow background running.",
                                    color = colors.textHi,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                            }
                            Icon(
                                imageVector = NavBeamIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.textLo,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                NavBeamCard(
                    glow = isConnected,
                    padding = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(52.dp),
                            ) {
                                if (isConnected) {
                                    Box(
                                        Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(colors.primary.copy(alpha = 0.12f * pulseAlpha)),
                                    )
                                    Box(
                                        Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(colors.primary.copy(alpha = 0.2f)),
                                    )
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isConnected) colors.primary else colors.surf2)
                                        .border(
                                            1.dp,
                                            if (isConnected) Color.Transparent else colors.line2,
                                            RoundedCornerShape(12.dp),
                                        ),
                                ) {
                                    Icon(
                                        imageVector = if (isConnected) NavBeamIcons.Motor else NavBeamIcons.Wifi,
                                        contentDescription = null,
                                        tint = if (isConnected) colors.onPrimary else colors.textLo,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }

                            Spacer(Modifier.width(14.dp))

                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = statusLabel,
                                        color = colors.textHi,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                        letterSpacing = (-0.3).sp,
                                    )
                                    if (isStreaming) {
                                        NavBeamBadge(label = "LIVE", tone = ChipTone.Primary)
                                    } else if (isSearching) {
                                        Box(
                                            Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(statusDot),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = statusSub,
                                    color = colors.textLo,
                                    fontSize = 12.5.sp,
                                    fontFamily = GeistFamily,
                                )
                            }
                        }

                        NavBeamDivider()

                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            if (dashUi.stage == ConnStage.OFFLINE || dashUi.stage == ConnStage.ERROR) {
                                NavBeamButton(
                                    label = "Connect",
                                    onClick = {
                                        if (!appViewModel.isWifiEnabled()) {
                                            dashViewModel.connect()
                                            runCatching { ctx.startActivity(appViewModel.wifiPanelIntent()) }
                                        } else if (hasEssentialPermissions()) {
                                            connectWithBackgroundCheck()
                                        } else {
                                            permissionLauncher.launch(requestedPermissions)
                                        }
                                    },
                                    icon = NavBeamIcons.Wifi,
                                    variant = BtnVariant.Primary,
                                    size = BtnSize.Sm,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                NavBeamButton(
                                    label = when (dashUi.stage) {
                                        ConnStage.CONNECTED, ConnStage.STREAMING -> "Disconnect"
                                        else -> "Cancel"
                                    },
                                    onClick = { dashViewModel.disconnect() },
                                    variant = when (dashUi.stage) {
                                        ConnStage.CONNECTED, ConnStage.STREAMING -> BtnVariant.Danger
                                        else -> BtnVariant.Ghost
                                    },
                                    size = BtnSize.Sm,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        if (dashUi.stage == ConnStage.WIFI || dashUi.stage == ConnStage.AUTH) {
                            NavBeamProgressBar(height = 3.dp)
                        }
                    }
                }

                NavBeamSearchBar(
                    query = searchQuery,
                    onQueryChange = { routeViewModel.setSearchQuery(it) },
                    onClear = {
                        routeViewModel.clearSearch()
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                    placeholder = "Search for a destination…",
                    onSearch = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                )

                if (predictions.isNotEmpty() || searchError != null) {
                    NavBeamCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        padding = 4.dp,
                    ) {
                        if (searchError != null) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp, horizontal = 12.dp),
                            ) {
                                Text(
                                    text = searchError!!,
                                    color = colors.alert,
                                    fontSize = 13.5.sp,
                                    fontFamily = GeistFamily,
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                predictions.forEachIndexed { index, prediction ->
                                    if (index > 0) NavBeamDivider(Modifier.padding(horizontal = 8.dp))
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                routeViewModel.selectPrediction(prediction)
                                                routeViewModel.clearSearch()
                                                focusManager.clearFocus()
                                                keyboardController?.hide()
                                                onNavigate("route")
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = prediction.primaryText,
                                            color = colors.textHi,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = GeistFamily,
                                        )
                                        val secondary = prediction.secondaryText
                                        if (secondary.isNotEmpty()) {
                                            Text(
                                                text = secondary,
                                                color = colors.textLo,
                                                fontSize = 12.sp,
                                                fontFamily = GeistFamily,
                                                modifier = Modifier.padding(top = 2.dp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (saved.isNotEmpty() || recents.isNotEmpty()) {
                    Column {
                        NavBeamEyebrow("Quick Pins", Modifier.padding(bottom = 8.dp, start = 2.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(saved) { loc ->
                                QuickPinChip(
                                    name = loc.name,
                                    icon = NavBeamIcons.LocationPin,
                                    onClick = {
                                        routeViewModel.selectSaved(loc)
                                        onNavigate("route")
                                    },
                                )
                            }
                            items(recents) { loc ->
                                QuickPinChip(
                                    name = loc.name.ifBlank { "Dropped Pin" },
                                    icon = NavBeamIcons.History,
                                    onClick = {
                                        routeViewModel.selectRecent(loc)
                                        onNavigate("route")
                                    },
                                )
                            }
                        }
                    }
                }

                Column {
                    NavBeamEyebrow("Ride Settings", Modifier.padding(bottom = 8.dp, start = 2.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            NavBeamQuickTile(
                                icon = if (menuUi.voiceMode == VoiceMode.OFF) NavBeamIcons.SpeakerOff else NavBeamIcons.Speaker,
                                label = "Voice",
                                value = when (menuUi.voiceMode) {
                                    VoiceMode.OFF -> "Off"
                                    VoiceMode.TONE -> "Tone"
                                    VoiceMode.FULL -> "Voice"
                                },
                                active = menuUi.voiceMode != VoiceMode.OFF,
                                onClick = menuViewModel::cycleVoiceMode,
                                modifier = Modifier.weight(1f),
                            )

                            NavBeamQuickTile(
                                icon = NavBeamIcons.Sync,
                                label = "Auto-Connect",
                                value = if (menuUi.autoConnect) "On Near" else "Off",
                                active = menuUi.autoConnect,
                                onClick = { menuViewModel.setAutoConnect(!menuUi.autoConnect) },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            NavBeamQuickTile(
                                icon = NavBeamIcons.Power,
                                label = "Screen Off",
                                value = if (menuUi.screenOff) "On" else "Off",
                                active = menuUi.screenOff,
                                onClick = { menuViewModel.setScreenOff(!menuUi.screenOff) },
                                modifier = Modifier.weight(1f),
                            )

                            NavBeamQuickTile(
                                icon = NavBeamIcons.Clock,
                                label = "Keep Dash Awake",
                                value = if (menuUi.keepAwake) "Always" else "Off",
                                active = menuUi.keepAwake,
                                onClick = { menuViewModel.setKeepAwake(!menuUi.keepAwake) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                val lastRide = remember(rides) { rides.firstOrNull() }
                if (lastRide != null) {
                    Column {
                        NavBeamEyebrow("Last Ride", Modifier.padding(bottom = 8.dp, start = 2.dp))
                        NavBeamCard(
                            modifier = Modifier.fillMaxWidth(),
                            padding = 16.dp,
                            onClick = { onNavigate("rides") },
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(colors.primaryTint),
                                    ) {
                                        Icon(
                                            imageVector = NavBeamIcons.Route,
                                            contentDescription = null,
                                            tint = colors.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
                                                .format(Date(lastRide.startMs)),
                                            color = colors.textHi,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = GeistFamily,
                                        )
                                        Text(
                                            text = "View full ride details",
                                            color = colors.textLo,
                                            fontSize = 12.sp,
                                            fontFamily = GeistFamily,
                                        )
                                    }
                                    Icon(
                                        imageVector = NavBeamIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = colors.textLo,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }

                                Spacer(Modifier.height(14.dp))
                                NavBeamDivider()
                                Spacer(Modifier.height(14.dp))

                                Row(modifier = Modifier.fillMaxWidth()) {
                                    NavBeamStat(
                                        value = "%.1f".format(lastRide.distanceKm),
                                        label = "km",
                                        valueColor = colors.primary,
                                        horizontalAlignment = Alignment.Start,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val sec = lastRide.durationSec
                                    val h = sec / 3600
                                    val m = (sec % 3600) / 60
                                    NavBeamStat(
                                        value = if (h > 0) "${h}h ${m}m" else "${m}m",
                                        label = "duration",
                                        horizontalAlignment = Alignment.Start,
                                        modifier = Modifier.weight(1f),
                                    )
                                    NavBeamStat(
                                        value = "%.0f".format(lastRide.avgSpeedKmh),
                                        label = "km/h avg",
                                        horizontalAlignment = Alignment.Start,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                HomeAppUpdateSection(
                    state = updateState,
                    currentVersion = currentAppVersion,
                    onOpenUpdates = appViewModel::openUpdateDialog,
                )
            }
        }
    }

    if (!activeProfile.isConfigured && profileUiState.pasteDialogVisible) {
        PasteProfileJsonDialog(
            pastedJson = profileUiState.pastedJson,
            pasteError = profileUiState.pasteError,
            onJsonChange = profileSetupViewModel::onPastedJsonChange,
            onPasteFromClipboard = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                profileSetupViewModel.pasteJsonFromClipboard(clipText)
            },
            onConfirm = profileSetupViewModel::validatePastedJson,
            onDismiss = profileSetupViewModel::dismissPasteDialog,
            confirmLabel = "Validate",
        )
    }

    if (!activeProfile.isConfigured && profileUiState.urlDialogVisible) {
        ImportProfileUrlDialog(
            urlInput = profileUiState.urlInput,
            previewHost = profileUiState.urlPreviewHost,
            urlError = profileUiState.urlError,
            isImporting = profileUiState.isImportingUrl,
            onUrlChange = profileSetupViewModel::onUrlInputChange,
            onPasteFromClipboard = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
                profileSetupViewModel.pasteUrlFromClipboard(clipText)
            },
            onImport = profileSetupViewModel::importFromUrl,
            onDismiss = profileSetupViewModel::dismissUrlDialog,
        )
    }

    val pendingProfile = profileUiState.pendingVerification
    if (!activeProfile.isConfigured && pendingProfile != null) {
        VerifyProfileDialog(
            pending = pendingProfile,
            onConfirm = {
                profileSetupViewModel.activatePendingProfile(
                    hasActiveConnection = dashUi.stage != ConnStage.OFFLINE && dashUi.stage != ConnStage.ERROR,
                    onDisconnect = dashViewModel::disconnect,
                    markOnboarded = true,
                )
            },
            onDismiss = profileSetupViewModel::dismissPendingVerification,
        )
    }
}

@Composable
private fun QuickPinChip(
    name: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surf2)
            .border(1.dp, colors.line2, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = name,
            color = colors.textHi,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
            maxLines = 1,
        )
    }
}

internal data class HomeAaActivityModel(
    val title: String,
    val badgeLabel: String,
    val detail: String,
    val endpoint: String,
    val isLiveOrConnected: Boolean,
    val showIndeterminateProgress: Boolean,
    val actionLabel: String,
    val targetRoute: String,
)

internal fun buildHomeAaActivityModel(aaUi: AaUiState): HomeAaActivityModel? {
    if (!aaUi.isActive) return null
    val endpoint = "${aaUi.config.host}:${aaUi.config.port}"
    return when (aaUi.connectionState) {
        AaConnectionState.PROJECTING -> HomeAaActivityModel(
            title = "Projecting Android Auto",
            badgeLabel = "LIVE",
            detail = aaUi.statusDetail,
            endpoint = endpoint,
            isLiveOrConnected = true,
            showIndeterminateProgress = false,
            actionLabel = "Open Live Screen",
            targetRoute = "android_auto_preview",
        )
        AaConnectionState.CONNECTED -> HomeAaActivityModel(
            title = "Android Auto Connected",
            badgeLabel = "CONNECTED",
            detail = aaUi.statusDetail,
            endpoint = endpoint,
            isLiveOrConnected = true,
            showIndeterminateProgress = false,
            actionLabel = "Open Preview",
            targetRoute = "android_auto_preview",
        )
        AaConnectionState.CONNECTING -> HomeAaActivityModel(
            title = "Connecting to Android Auto…",
            badgeLabel = "CONNECTING",
            detail = aaUi.statusDetail,
            endpoint = endpoint,
            isLiveOrConnected = false,
            showIndeterminateProgress = true,
            actionLabel = "Open Auto",
            targetRoute = "android_auto",
        )
        AaConnectionState.WAITING_FOR_SERVER -> HomeAaActivityModel(
            title = "Waiting for Android Auto",
            badgeLabel = "WAITING",
            detail = aaUi.statusDetail,
            endpoint = endpoint,
            isLiveOrConnected = false,
            showIndeterminateProgress = true,
            actionLabel = "Open Auto",
            targetRoute = "android_auto",
        )
        AaConnectionState.IDLE,
        AaConnectionState.ERROR,
        -> null
    }
}

@Composable
private fun HomeAaActivityCard(
    model: HomeAaActivityModel,
    onStopAa: () -> Unit,
    onOpenTarget: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val accent = if (model.isLiveOrConnected) colors.primary else colors.warn
    val accentTint = if (model.isLiveOrConnected) colors.primaryTint else colors.warnTint
    val badgeTone = if (model.isLiveOrConnected) ChipTone.Primary else ChipTone.Warn

    NavBeamCard(
        glow = model.isLiveOrConnected,
        padding = 16.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentTint),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Dash,
                        contentDescription = "Android Auto Active",
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "ANDROID AUTO",
                        color = accent,
                        style = NavBeamTheme.typography.badge,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = model.title,
                        color = colors.textHi,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                NavBeamBadge(label = model.badgeLabel, tone = badgeTone)
            }

            Spacer(Modifier.height(12.dp))
            NavBeamDivider()
            Spacer(Modifier.height(10.dp))

            Text(
                text = model.detail,
                color = colors.textMid,
                fontSize = 12.5.sp,
                fontFamily = GeistFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = model.endpoint,
                color = colors.textLo,
                fontSize = 11.5.sp,
                fontFamily = GeistMonoFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (model.showIndeterminateProgress) {
                Spacer(Modifier.height(10.dp))
                NavBeamProgressBar(
                    progress = null,
                    height = 4.dp,
                    color = colors.warn,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                NavBeamButton(
                    label = "Stop AA",
                    onClick = onStopAa,
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                    modifier = Modifier.weight(1f),
                )
                NavBeamButton(
                    label = model.actionLabel,
                    onClick = onOpenTarget,
                    icon = NavBeamIcons.Dash,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Sm,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun HomeAppUpdateBanner(
    state: AppUpdateState,
    currentVersion: String,
    onOpenDialog: () -> Unit,
    onDownload: (GitHubRelease) -> Unit,
    onInstall: (String) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val badgeText: String
    val titleText: String
    val detailText: String
    val chipLabel: String
    val chipTone: ChipTone

    when (state) {
        is AppUpdateState.Available -> {
            badgeText = "APP UPDATE"
            titleText = "NavBeam v${state.release.versionName} available"
            detailText = "Installed v$currentVersion · Ready to download from GitHub Releases"
            chipLabel = "NEW"
            chipTone = ChipTone.Primary
        }
        is AppUpdateState.Downloading -> {
            val pct = if (state.totalBytes > 0L) {
                "${((state.downloadedBytes * 100L) / state.totalBytes).coerceIn(0L, 100L)}%"
            } else {
                "…"
            }
            badgeText = "DOWNLOADING UPDATE"
            titleText = "NavBeam v${state.release.versionName}"
            detailText = "Downloading APK ($pct)"
            chipLabel = pct
            chipTone = ChipTone.Primary
        }
        is AppUpdateState.ReadyToInstall -> {
            badgeText = "READY TO INSTALL"
            titleText = "NavBeam v${state.release.versionName} downloaded"
            detailText = if (state.sha256Verified) "SHA-256 verified · Tap to install update" else "Verified · Tap to install update"
            chipLabel = "READY"
            chipTone = ChipTone.Success
        }
        is AppUpdateState.Installing -> {
            badgeText = "INSTALLING UPDATE"
            titleText = "NavBeam v${state.release.versionName}"
            detailText = "Installing in the background via Android PackageInstaller…"
            chipLabel = "INSTALLING"
            chipTone = ChipTone.Primary
        }
        else -> return
    }

    NavBeamCard(
        glow = true,
        padding = 16.dp,
        onClick = onOpenDialog,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (state is AppUpdateState.ReadyToInstall) colors.successTint else colors.primaryTint),
                ) {
                    Icon(
                        imageVector = if (state is AppUpdateState.ReadyToInstall) NavBeamIcons.Verified else NavBeamIcons.Download,
                        contentDescription = null,
                        tint = if (state is AppUpdateState.ReadyToInstall) colors.success else colors.primary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = badgeText,
                        color = if (state is AppUpdateState.ReadyToInstall) colors.success else colors.primary,
                        style = NavBeamTheme.typography.badge,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = titleText,
                        color = colors.textHi,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                NavBeamBadge(label = chipLabel, tone = chipTone)
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = detailText,
                color = colors.textMid,
                fontSize = 12.5.sp,
                fontFamily = GeistFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (state is AppUpdateState.Downloading || state is AppUpdateState.Installing) {
                val progress = if (state is AppUpdateState.Downloading && state.totalBytes > 0L) {
                    (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                Spacer(Modifier.height(10.dp))
                NavBeamProgressBar(
                    progress = progress,
                    height = 5.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(12.dp))

            when (state) {
                is AppUpdateState.Available -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = "Release Notes",
                            onClick = onOpenDialog,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = "Update App",
                            onClick = { onDownload(state.release) },
                            icon = NavBeamIcons.Download,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is AppUpdateState.Downloading -> {
                    NavBeamButton(
                        label = "View Progress",
                        onClick = onOpenDialog,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is AppUpdateState.ReadyToInstall -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamButton(
                            label = "Details",
                            onClick = onOpenDialog,
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                        NavBeamButton(
                            label = "Install Update",
                            onClick = { onInstall(state.apkPath) },
                            icon = NavBeamIcons.Check,
                            variant = BtnVariant.Primary,
                            size = BtnSize.Sm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is AppUpdateState.Installing -> {
                    NavBeamButton(
                        label = "Installing in Background…",
                        onClick = onOpenDialog,
                        variant = BtnVariant.Secondary,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun HomeAppUpdateSection(
    state: AppUpdateState,
    currentVersion: String,
    onOpenUpdates: () -> Unit,
) {
    val (title, sub, chipLabel, chipTone, iconTone) = when (state) {
        AppUpdateState.Idle -> UpdateRowPresentation(
            title = "Check for Updates",
            sub = "Current v$currentVersion · GitHub Releases",
            chipLabel = "Check",
            chipTone = ChipTone.Neutral,
            iconTone = IconTone.Neutral,
        )
        AppUpdateState.Checking -> UpdateRowPresentation(
            title = "Checking for Updates…",
            sub = "Current v$currentVersion · GitHub Releases",
            chipLabel = "Checking",
            chipTone = ChipTone.Warn,
            iconTone = IconTone.Warn,
        )
        is AppUpdateState.UpToDate -> UpdateRowPresentation(
            title = "Check for Updates",
            sub = "Up to date (v${state.currentVersion}) · Tap to recheck",
            chipLabel = "Check",
            chipTone = ChipTone.Success,
            iconTone = IconTone.Success,
        )
        is AppUpdateState.Available -> UpdateRowPresentation(
            title = "Update App",
            sub = "v$currentVersion → v${state.release.versionName} · Tap to update",
            chipLabel = "Update",
            chipTone = ChipTone.Primary,
            iconTone = IconTone.Primary,
        )
        is AppUpdateState.Downloading -> {
            val pct = if (state.totalBytes > 0L) {
                "${((state.downloadedBytes * 100L) / state.totalBytes).coerceIn(0L, 100L)}%"
            } else {
                "…"
            }
            UpdateRowPresentation(
                title = "Downloading Update…",
                sub = "NavBeam v${state.release.versionName} ($pct)",
                chipLabel = pct,
                chipTone = ChipTone.Primary,
                iconTone = IconTone.Primary,
            )
        }
        is AppUpdateState.ReadyToInstall -> UpdateRowPresentation(
            title = "Install App Update",
            sub = "NavBeam v${state.release.versionName} ready · Tap to install",
            chipLabel = "Install",
            chipTone = ChipTone.Success,
            iconTone = IconTone.Primary,
        )
        is AppUpdateState.Installing -> UpdateRowPresentation(
            title = "Installing Update…",
            sub = "Applying NavBeam v${state.release.versionName} in background",
            chipLabel = "Installing",
            chipTone = ChipTone.Primary,
            iconTone = IconTone.Primary,
        )
        is AppUpdateState.Error -> UpdateRowPresentation(
            title = "Check for Updates",
            sub = state.message,
            chipLabel = "Retry",
            chipTone = ChipTone.Alert,
            iconTone = IconTone.Alert,
        )
    }

    Column {
        NavBeamEyebrow("App Updates", Modifier.padding(bottom = 8.dp, start = 2.dp))
        NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
            NavBeamRow(
                icon = NavBeamIcons.Download,
                iconTone = iconTone,
                title = title,
                sub = sub,
                trailingContent = {
                    NavBeamChip(
                        label = chipLabel,
                        tone = chipTone,
                        dot = state is AppUpdateState.Available || state is AppUpdateState.ReadyToInstall,
                    )
                },
                onClick = onOpenUpdates,
            )
        }
    }
}

private data class UpdateRowPresentation(
    val title: String,
    val sub: String,
    val chipLabel: String,
    val chipTone: ChipTone,
    val iconTone: IconTone,
)

