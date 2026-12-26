package io.github.saltmango.navbeam.ui.screens

import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.core.AppPermissionsCatalog
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import io.github.saltmango.navbeam.viewmodel.MenuEvent
import io.github.saltmango.navbeam.viewmodel.MenuViewModel
import io.github.saltmango.navbeam.viewmodel.ThemeMode

@Composable
fun MenuScreen(
    appViewModel: AppViewModel,
    dashViewModel: DashViewModel,
    menuViewModel: MenuViewModel,
    onNavigate: (String) -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dashUi by dashViewModel.ui.collectAsState()
    val themeMode by appViewModel.themeMode.collectAsState()
    val uiState by menuViewModel.uiState.collectAsState()
    val updateState by menuViewModel.updateState.collectAsState()
    val activeProfile by menuViewModel.activeProfile.collectAsState()
    val ctx = LocalContext.current

    var showQualityDialog by remember { mutableStateOf(false) }
    var showNavModeDialog by remember { mutableStateOf(false) }
    var showCustomConfigDialog by remember { mutableStateOf(false) }
    var showBikeNameDialog by remember { mutableStateOf(false) }
    var showDashWifiDialog by remember { mutableStateOf(false) }
    var showMapProviderSheet by remember { mutableStateOf(false) }
    var showJoystickSheet by remember { mutableStateOf(false) }
    var showAttributionDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    fun answerGranted() = ContextCompat.checkSelfPermission(
        ctx,
        Manifest.permission.ANSWER_PHONE_CALLS,
    ) == PackageManager.PERMISSION_GRANTED
    var callAnswerGranted by remember { mutableStateOf(answerGranted()) }
    var permissionItems by remember {
        mutableStateOf(AppPermissionsCatalog.snapshot(ctx, includeLocation = true))
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                menuViewModel.refreshState()
                callAnswerGranted = answerGranted()
                permissionItems = AppPermissionsCatalog.snapshot(ctx, includeLocation = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val callPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        callAnswerGranted = it
        permissionItems = AppPermissionsCatalog.snapshot(ctx, includeLocation = true)
    }
    val installPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        menuViewModel.onInstallPermissionResult()
    }
    val toggleCallAnswer: (Boolean) -> Unit = { enabled ->
        menuViewModel.setJoystickCallAnswer(enabled)
        if (enabled && !callAnswerGranted) {
            callPermLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS)
        }
    }

    LaunchedEffect(Unit) {
        menuViewModel.refreshState()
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
                is MenuEvent.RequestInstallPermission -> {
                    val launched = runCatching {
                        installPermLauncher.launch(event.primaryIntent)
                    }.isSuccess || runCatching {
                        installPermLauncher.launch(event.fallbackIntent)
                    }.isSuccess
                    if (!launched) {
                        Toast.makeText(ctx, "Unable to open install permission settings", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val voice = when (uiState.voiceMode) {
        VoiceMode.OFF -> "Off"
        VoiceMode.TONE -> "Tone"
        VoiceMode.FULL -> "Voice"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(title = "Menu")

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBeamCard(
                modifier = Modifier.fillMaxWidth(),
                padding = 16.dp,
                onClick = { showBikeNameDialog = true },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(NavBeamTheme.shapes.button)
                            .background(colors.primaryTint),
                    ) {
                        Text(
                            text = uiState.bikeName.firstOrNull()?.uppercase() ?: "H",
                            color = colors.primary,
                            fontFamily = GeistMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = uiState.bikeName,
                            color = colors.textHi,
                            style = NavBeamTheme.typography.cardTitle,
                        )
                        Text(
                            text = "Rider Profile",
                            color = colors.textMid,
                            style = NavBeamTheme.typography.bodySecondary,
                        )
                    }
                }
            }

            NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                NavBeamRow(
                    title = "Rides",
                    sub = "Past recorded trips and stats",
                    icon = NavBeamIcons.History,
                    onClick = { onNavigate("rides") },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    title = "Saved Maps",
                    sub = "Journey maps from cast tracker · view & share",
                    icon = NavBeamIcons.Map,
                    onClick = { onNavigate("saved_maps") },
                )
            }

            NavBeamSection("Map & Routing API") {
                val hasDirectionsKey = uiState.directionsApiKey.isNotBlank()
                val hasRoutesKey = uiState.routesApiKey.isNotBlank()
                val zoneCount = uiState.downloadedZones.size
                val isReady: Boolean
                val providerTitle: String
                val providerSub: String
                val providerIcon: androidx.compose.ui.graphics.vector.ImageVector
                when (uiState.mapProviderMode) {
                    MapProviderMode.DIRECTIONS -> {
                        providerTitle = "Google Directions API"
                        providerSub = if (hasDirectionsKey) "Road & two-wheeler routing" else "API key required · Tap to set up"
                        providerIcon = NavBeamIcons.Route
                        isReady = hasDirectionsKey
                    }
                    MapProviderMode.ROUTES -> {
                        providerTitle = "Google Routes API"
                        providerSub = if (hasRoutesKey) "Traffic-aware v2 routing" else "API key required · Tap to set up"
                        providerIcon = NavBeamIcons.Navi
                        isReady = hasRoutesKey
                    }
                    MapProviderMode.OSM -> {
                        providerTitle = "OpenStreetMap"
                        providerSub = if (zoneCount > 0) {
                            val zoneWord = if (zoneCount == 1) "zone" else "zones"
                            "Offline Maps · $zoneCount $zoneWord ready"
                        } else {
                            "Offline Maps · Tap to download"
                        }
                        providerIcon = NavBeamIcons.Map
                        isReady = zoneCount > 0
                    }
                }
                NavBeamRow(
                    icon = providerIcon,
                    iconTone = if (isReady) IconTone.Primary else IconTone.Alert,
                    title = providerTitle,
                    sub = providerSub,
                    trailingContent = if (isReady) {
                        null
                    } else {
                        {
                            val isOsm = uiState.mapProviderMode == MapProviderMode.OSM
                            NavBeamChip(
                                label = if (isOsm) "Download Map" else "Setup",
                                tone = ChipTone.Alert,
                                dot = true,
                                modifier = if (isOsm) {
                                    Modifier
                                        .clip(NavBeamTheme.shapes.chip)
                                        .clickable { onNavigate("offline_maps") }
                                } else {
                                    Modifier
                                },
                            )
                        }
                    },
                    onClick = { showMapProviderSheet = true },
                )
            }

            NavBeamSection("Display Connection") {
                NavBeamRow(
                    icon = NavBeamIcons.Sync,
                    title = "Auto-connect on start",
                    sub = "Suggest paired Wi-Fi so Android joins when near",
                    trailingContent = {
                        NavBeamToggle(uiState.autoConnect) { menuViewModel.setAutoConnect(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                val dashWifiSummary = if (dashUi.ssid.isNotBlank()) {
                    dashUi.ssid
                } else {
                    val prefix = dashUi.ssidPrefix.ifBlank { activeProfile.network.defaultSsidPrefix }
                    "Auto-discover ($prefix*)"
                }
                NavBeamRow(
                    icon = NavBeamIcons.Wifi,
                    title = "Dash Wi-Fi (SSID & password)",
                    sub = dashWifiSummary,
                    onClick = { showDashWifiDialog = true },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                val hasForgetOption = dashUi.ssid.isNotBlank()
                val showQuality = dashUi.navMode == "Map"
                NavBeamRow(
                    icon = NavBeamIcons.Navi,
                    title = "Navigation mode",
                    sub = when (dashUi.navMode) {
                        "Arrow" -> "Arrow · directions only"
                        else -> "Map · full video cast"
                    },
                    onClick = { showNavModeDialog = true },
                )
                if (showQuality) {
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    NavBeamRow(
                        icon = NavBeamIcons.Zap,
                        title = "Stream quality",
                        sub = when (dashUi.streamQuality) {
                            "Max" -> "Max · maximum performance"
                            "Smooth" -> "Smooth · 6 fps / 3 fps @ 400 kbps"
                            "RE Stock" -> "RE Stock · official APK values"
                            "Battery Saver" -> "Battery Saver · saves power"
                            "Custom" -> "Custom · tap to configure"
                            else -> "Balanced · default"
                        },
                        onClick = { showQualityDialog = true },
                    )
                }
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Wrench,
                    title = "Hardware profile",
                    sub = if (activeProfile.isConfigured) {
                        "${activeProfile.name} · ${activeProfile.display.width}×${activeProfile.display.height}"
                    } else {
                        "No profile uploaded · Tap to set up"
                    },
                    onClick = { onNavigate("profile_setup") },
                )
                if (hasForgetOption) {
                    NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                    NavBeamRow(
                        icon = NavBeamIcons.Lock,
                        iconTone = IconTone.Alert,
                        title = "Forget Paired Dash",
                        sub = "Allows connecting to a different dash",
                        trailingContent = {
                            Text(
                                text = "Forget",
                                color = colors.alert,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = GeistFamily,
                            )
                        },
                        onClick = { dashViewModel.forgetDash() },
                    )
                }
            }

            NavBeamSection("Map Preferences") {
                NavBeamRow(
                    icon = NavBeamIcons.Navi,
                    title = "Heading-up Map",
                    sub = "Rotates map to travel direction",
                    trailingContent = {
                        NavBeamToggle(on = dashUi.headingUp, onChange = { dashViewModel.toggleHeadingUp() })
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Cross,
                    title = "Map Adjust Mode",
                    sub = "Allows pan controls to adjust the preview map",
                    trailingContent = {
                        NavBeamToggle(on = dashUi.adjustMode, onChange = { dashViewModel.setAdjustMode(it) })
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Open Map Preview",
                    sub = "Live preview & dashboard cockpit",
                    onClick = { onNavigate("dash") },
                )
            }

            NavBeamSection("Ride Optimization") {
                NavBeamRow(
                    icon = NavBeamIcons.Power,
                    title = "Turn phone screen off",
                    sub = "Map keeps streaming to the dash",
                    trailingContent = {
                        NavBeamToggle(uiState.screenOff) { menuViewModel.setScreenOff(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Keep dash awake",
                    sub = "Prevent display sleep",
                    trailingContent = {
                        NavBeamToggle(uiState.keepAwake) { menuViewModel.setKeepAwake(it) }
                    },
                )
            }

            val customJoystickCount = remember(uiState.dashJoystick) {
                countCustomJoystickBindings(uiState.dashJoystick)
            }

            NavBeamSection("Alerts & Media") {
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Dash joystick",
                    sub = if (customJoystickCount == 0) "Default layout · tap to customize"
                    else "$customJoystickCount custom ${if (customJoystickCount == 1) "binding" else "bindings"} · tap to customize",
                    trailingIcon = true,
                    onClick = { showJoystickSheet = true },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Action name on the dash",
                    sub = if (uiState.dashActionEcho) "Enabled · briefly shows each joystick action on the dash"
                    else "Disabled · keep the route title unchanged on taps",
                    trailingContent = {
                        NavBeamToggle(uiState.dashActionEcho) { enabled ->
                            menuViewModel.setDashActionEcho(enabled)
                        }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Answer calls from joystick",
                    sub = when {
                        uiState.joystickCallAnswer && callAnswerGranted -> "Enabled · Up answers, Down rejects"
                        uiState.joystickCallAnswer -> "Enabled via dialer notification · grant phone permission for fallback"
                        else -> "Disabled · enable to answer incoming calls from the dash"
                    },
                    trailingContent = {
                        NavBeamToggle(uiState.joystickCallAnswer, onChange = toggleCallAnswer)
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Gauge,
                    title = "Phone status on dash",
                    sub = if (uiState.dashPhoneStatus) "Enabled · live battery, charging, GPS, signal & volume"
                    else "Disabled · dash shows static placeholder values",
                    trailingContent = {
                        NavBeamToggle(uiState.dashPhoneStatus) { enabled ->
                            menuViewModel.setDashPhoneStatus(enabled)
                        }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Gauge,
                    title = "Fuel range on dash map",
                    sub = if (uiState.showFuelRangeOnDash) "Enabled · shows DTE range from the dash on the map"
                    else "Disabled · hide fuel range badge on the dash map",
                    trailingContent = {
                        NavBeamToggle(uiState.showFuelRangeOnDash) { enabled ->
                            menuViewModel.setShowFuelRangeOnDash(enabled)
                        }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Gauge,
                    title = "GPS speed on dash map",
                    sub = if (uiState.showGpsSpeedOnDash) "Enabled · shows live GPS speed badge on the map"
                    else "Disabled · hide GPS speed badge on the dash map",
                    trailingContent = {
                        NavBeamToggle(uiState.showGpsSpeedOnDash) { enabled ->
                            menuViewModel.setShowGpsSpeedOnDash(enabled)
                        }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Who’s calling",
                    sub = when {
                        uiState.dashCaller && uiState.mediaAccessGranted -> "Enabled · caller name sent to the dash during calls"
                        uiState.dashCaller -> "Enabled · requires notification access"
                        else -> "Disabled · hide incoming call info on the dash"
                    },
                    trailingContent = {
                        NavBeamToggle(uiState.dashCaller) { enabled ->
                            menuViewModel.setDashCaller(enabled)
                            if (enabled && !uiState.mediaAccessGranted) {
                                menuViewModel.requestNotificationAccessSettings()
                            }
                        }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Call notice on the dash",
                    sub = if (uiState.dashCallCard) "Enabled · compact call banner over the map"
                    else "Disabled · native full-screen dash call popup",
                    trailingContent = {
                        NavBeamToggle(uiState.dashCallCard) { enabled ->
                            menuViewModel.setDashCallCard(enabled)
                        }
                    },
                )
            }

            NavBeamSection("Map & dash style", contentPadding = 14.dp) {
                NavBeamSegmentedControl(
                    options = DashStylePreference.entries.map { it.name },
                    selected = uiState.dashStyle.name,
                    onSelect = { menuViewModel.setDashStyle(DashStylePreference.valueOf(it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            NavBeamSection("Audio Guidance", contentPadding = 14.dp) {
                NavBeamSegmentedControl(
                    options = listOf("Off", "Tone", "Voice"),
                    selected = voice,
                    onSelect = {
                        menuViewModel.setVoiceMode(
                            when (it) {
                                "Off" -> VoiceMode.OFF
                                "Voice" -> VoiceMode.FULL
                                else -> VoiceMode.TONE
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            NavBeamSection("Theme", contentPadding = 14.dp) {
                NavBeamSegmentedControl(
                    options = listOf("Light", "Dark", "System"),
                    selected = when (themeMode) {
                        ThemeMode.Light -> "Light"
                        ThemeMode.Dark -> "Dark"
                        ThemeMode.System -> "System"
                    },
                    onSelect = {
                        val mode = when (it) {
                            "Light" -> ThemeMode.Light
                            "Dark" -> ThemeMode.Dark
                            else -> ThemeMode.System
                        }
                        appViewModel.setThemeMode(mode)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = when (themeMode) {
                        ThemeMode.Light -> "Light mode — bright high-contrast daytime interface"
                        ThemeMode.Dark -> "Dark mode — deep dusk slate for low-glare night riding"
                        ThemeMode.System -> "System — automatically follows device theme"
                    },
                    color = colors.textLo,
                    style = NavBeamTheme.typography.caption,
                    modifier = Modifier.padding(top = 10.dp, start = 4.dp),
                )
            }

            NavBeamSection("Distance Units", contentPadding = 14.dp) {
                NavBeamSegmentedControl(
                    options = listOf("Kilometres", "Miles"),
                    selected = uiState.units,
                    onSelect = menuViewModel::setUnits,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val grantedPermCount = remember(permissionItems) { permissionItems.count { it.isGranted } }
            val totalPermCount = permissionItems.size
            val allPermsGranted = grantedPermCount == totalPermCount
            NavBeamSection("Permissions") {
                NavBeamRow(
                    icon = NavBeamIcons.Verified,
                    iconTone = if (allPermsGranted) IconTone.Success else IconTone.Warn,
                    title = "Permissions",
                    sub = "$grantedPermCount of $totalPermCount enabled · Location, dash, audio & updates",
                    trailingContent = {
                        NavBeamChip(
                            label = "$grantedPermCount/$totalPermCount",
                            tone = if (allPermsGranted) ChipTone.Success else ChipTone.Warn,
                            dot = true,
                        )
                    },
                    onClick = menuViewModel::openPermissionsDialog,
                )
            }

            NavBeamSection("Diagnostics & Bug Reports") {
                NavBeamRow(
                    icon = NavBeamIcons.Flag,
                    title = "Report Issue on GitHub",
                    sub = "Pre-fills crash trace & ride performance (zero personal data)",
                    trailingIcon = true,
                    onClick = if (uiState.exportingDiag) null else menuViewModel::reportDiagnosticsOnGitHub,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                val sizeLabel = remember(uiState.diagSummary.totalBytes) {
                    val bytes = uiState.diagSummary.totalBytes
                    when {
                        bytes < 1024L -> "$bytes B"
                        bytes < (1024L * 1024L) -> "${bytes / 1024L} KB"
                        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
                    }
                }
                val diagSub = if (uiState.diagSummary.fileCount == 0) {
                    "Stored on device only · no logs yet"
                } else {
                    "${uiState.diagSummary.fileCount} files (${uiState.diagSummary.crashCount} crash, ${uiState.diagSummary.rideCount} ride) · $sizeLabel"
                }
                NavBeamRow(
                    icon = NavBeamIcons.Share,
                    title = if (uiState.exportingDiag) "Preparing diagnostics…" else "Share Diagnostics (.zip)",
                    sub = diagSub,
                    trailingIcon = true,
                    onClick = if (uiState.exportingDiag) null else menuViewModel::shareDiagnosticsZip,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Trash,
                    iconTone = if (uiState.diagSummary.fileCount > 0) IconTone.Alert else IconTone.Neutral,
                    title = "Clear Local Logs",
                    sub = "Delete local crash, exit, and ride logs",
                    trailingContent = {
                        Text(
                            text = "Clear",
                            color = if (uiState.diagSummary.fileCount > 0) colors.alert else colors.textLo,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = GeistFamily,
                        )
                    },
                    onClick = if (uiState.diagSummary.fileCount == 0) null else menuViewModel::clearDiagLogs,
                )
            }

            NavBeamSection("Legal & Attribution") {
                NavBeamRow(
                    icon = NavBeamIcons.Map,
                    title = "Data & Open-Source Licenses",
                    sub = OsmAttribution.MENU_SUMMARY,
                    trailingIcon = true,
                    onClick = { showAttributionDialog = true },
                )
            }

            NavBeamSection("App Updates") {
                val (updateTitle, updateSub, updateChip, chipTone) = when (val st = updateState) {
                    AppUpdateState.Idle -> UpdateMenuRowModel(
                        title = "Check for updates",
                        sub = "Current version v${uiState.appVersion} · GitHub Releases",
                        chip = "Check",
                        tone = ChipTone.Neutral,
                    )
                    AppUpdateState.Checking -> UpdateMenuRowModel(
                        title = "Checking for updates…",
                        sub = "Current version v${uiState.appVersion}",
                        chip = "Checking",
                        tone = ChipTone.Warn,
                    )
                    is AppUpdateState.UpToDate -> UpdateMenuRowModel(
                        title = "Up to date",
                        sub = "Current version v${st.currentVersion} · Tap to recheck",
                        chip = "Check",
                        tone = ChipTone.Success,
                    )
                    is AppUpdateState.Available -> UpdateMenuRowModel(
                        title = "Update available",
                        sub = "v${uiState.appVersion} → v${st.release.versionName} · Tap to view & install",
                        chip = "Update",
                        tone = ChipTone.Primary,
                    )
                    is AppUpdateState.Downloading -> {
                        val pct = if (st.totalBytes > 0L) {
                            "${((st.downloadedBytes * 100L) / st.totalBytes).coerceIn(0L, 100L)}%"
                        } else {
                            "…"
                        }
                        UpdateMenuRowModel(
                            title = "Downloading update…",
                            sub = "NavBeam v${st.release.versionName} ($pct)",
                            chip = pct,
                            tone = ChipTone.Primary,
                        )
                    }
                    is AppUpdateState.ReadyToInstall -> UpdateMenuRowModel(
                        title = "Ready to install",
                        sub = "NavBeam v${st.release.versionName} downloaded · Tap to install",
                        chip = "Install",
                        tone = ChipTone.Success,
                    )
                    is AppUpdateState.Installing -> UpdateMenuRowModel(
                        title = "Installing update…",
                        sub = "Applying NavBeam v${st.release.versionName} in background",
                        chip = "Installing",
                        tone = ChipTone.Primary,
                    )
                    is AppUpdateState.Error -> UpdateMenuRowModel(
                        title = "Check for updates",
                        sub = st.message,
                        chip = "Retry",
                        tone = ChipTone.Alert,
                    )
                }
                NavBeamRow(
                    icon = NavBeamIcons.Download,
                    iconTone = when (updateState) {
                        is AppUpdateState.Available,
                        is AppUpdateState.Downloading,
                        is AppUpdateState.ReadyToInstall,
                        is AppUpdateState.Installing,
                        -> IconTone.Primary
                        is AppUpdateState.Error -> IconTone.Alert
                        is AppUpdateState.UpToDate -> IconTone.Success
                        else -> IconTone.Neutral
                    },
                    title = updateTitle,
                    sub = updateSub,
                    trailingContent = {
                        NavBeamChip(
                            label = updateChip,
                            tone = chipTone,
                            dot = updateState is AppUpdateState.Available ||
                                updateState is AppUpdateState.ReadyToInstall,
                        )
                    },
                    onClick = menuViewModel::openUpdateDialog,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Sync,
                    title = "Check automatically on launch",
                    sub = if (uiState.autoCheckUpdates) "Checks GitHub Releases once at app startup"
                    else "Disabled · check manually from this screen",
                    trailingContent = {
                        NavBeamToggle(uiState.autoCheckUpdates) { menuViewModel.setAutoCheckUpdates(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Verified,
                    iconTone = if (uiState.canInstallUpdates) IconTone.Success else IconTone.Warn,
                    title = "Install unknown apps",
                    sub = if (uiState.canInstallUpdates) "Allowed · can install downloaded APK updates"
                    else "Not allowed · required to install updates from GitHub",
                    trailingContent = {
                        NavBeamChip(
                            label = if (uiState.canInstallUpdates) "Allowed" else "Allow",
                            tone = if (uiState.canInstallUpdates) ChipTone.Success else ChipTone.Warn,
                            dot = true,
                        )
                    },
                    onClick = menuViewModel::requestInstallPermissionSettings,
                )
            }

            Text(
                text = "NAVBEAM v${uiState.appVersion}",
                color = colors.textLo,
                style = NavBeamTheme.typography.monoSmall,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp),
            )
        }
    }

    if (showQualityDialog) {
        StreamQualityDialog(
            currentQuality = dashUi.streamQuality,
            onSelect = { q ->
                dashViewModel.setStreamQuality(q)
                showQualityDialog = false
                if (q == "Custom") showCustomConfigDialog = true
            },
            onDismiss = { showQualityDialog = false },
        )
    }

    if (showCustomConfigDialog) {
        CustomConfigDialog(
            dashViewModel = dashViewModel,
            onDismiss = { showCustomConfigDialog = false },
        )
    }

    if (showNavModeDialog) {
        NavModeDialog(
            currentMode = dashUi.navMode,
            onSelect = { mode ->
                dashViewModel.setNavMode(mode)
                showNavModeDialog = false
            },
            onDismiss = { showNavModeDialog = false },
        )
    }

    if (showBikeNameDialog) {
        BikeNameDialog(
            initialName = uiState.bikeName,
            onSave = { newName ->
                menuViewModel.setBikeName(newName)
                showBikeNameDialog = false
            },
            onDismiss = { showBikeNameDialog = false },
        )
    }

    if (showDashWifiDialog) {
        val fallbackPrefix = activeProfile.network.defaultSsidPrefix.ifBlank { "RE_" }
        DashWifiCredentialsDialog(
            initialSsid = dashUi.ssid,
            initialPrefix = dashUi.ssidPrefix.ifBlank { fallbackPrefix },
            initialPassword = dashUi.wifiPassword,
            defaultPrefix = fallbackPrefix,
            onSave = { ssid, prefix, password ->
                dashViewModel.setSsid(ssid)
                dashViewModel.setSsidPrefix(prefix)
                dashViewModel.setWifiPassword(password)
                showDashWifiDialog = false
            },
            onDismiss = { showDashWifiDialog = false },
        )
    }

    if (showMapProviderSheet) {
        RouteMapProviderBottomSheet(
            selectedMode = uiState.mapProviderMode,
            hasDirectionsKey = uiState.directionsApiKey.isNotBlank(),
            hasRoutesKey = uiState.routesApiKey.isNotBlank(),
            downloadedZoneCount = uiState.downloadedZones.size,
            verifyingMode = uiState.apiKeyVerifyingMode,
            verifyError = uiState.apiKeyVerifyError,
            onSelectMode = menuViewModel::setMapProviderMode,
            onVerifyAndSaveKey = { mode, key ->
                menuViewModel.verifyAndSaveApiKey(mode, key) {
                    showMapProviderSheet = false
                }
            },
            onClearKey = { mode ->
                menuViewModel.saveApiKey(mode, "", alsoSelectMode = false)
            },
            onOpenOfflineZones = {
                menuViewModel.clearApiKeyVerifyError()
                showMapProviderSheet = false
                onNavigate("offline_maps")
            },
            onClearVerifyError = menuViewModel::clearApiKeyVerifyError,
            onDismiss = {
                menuViewModel.clearApiKeyVerifyError()
                showMapProviderSheet = false
            },
        )
    }

    if (showJoystickSheet) {
        DashJoystickBottomSheet(
            bindings = uiState.dashJoystick,
            callAnswerEnabled = uiState.joystickCallAnswer,
            callAnswerGranted = callAnswerGranted,
            onSetBinding = menuViewModel::setDashJoystickBinding,
            onReset = menuViewModel::resetDashJoystickBindings,
            onToggleCallAnswer = toggleCallAnswer,
            onDismiss = { showJoystickSheet = false },
        )
    }

    if (showAttributionDialog) {
        DataAttributionDialog(onDismiss = { showAttributionDialog = false })
    }

    if (uiState.showNotificationAccessDisclosure) {
        NotificationAccessDisclosureDialog(
            isGranted = uiState.mediaAccessGranted,
            onConfirm = menuViewModel::confirmNotificationAccessSettings,
            onDismiss = menuViewModel::dismissNotificationAccessDisclosure,
        )
    }

    if (uiState.showPermissionsDialog) {
        val grantedPermCount = permissionItems.count { it.isGranted }
        PermissionsModalDialog(
            includeLocation = true,
            title = "Permissions",
            subtitle = "$grantedPermCount of ${permissionItems.size} permissions enabled",
            primaryDismissLabel = "Done",
            onPermissionsChanged = {
                appViewModel.refreshSystemReadiness()
                menuViewModel.refreshState()
                callAnswerGranted = answerGranted()
                permissionItems = AppPermissionsCatalog.snapshot(ctx, includeLocation = true)
            },
            onDismiss = menuViewModel::dismissPermissionsDialog,
        )
    }

    if (uiState.showInstallPermissionDisclosure) {
        InstallAppsPermissionDisclosureDialog(
            isGranted = uiState.canInstallUpdates,
            onConfirm = menuViewModel::confirmInstallPermissionSettings,
            onDismiss = menuViewModel::dismissInstallPermissionDisclosure,
        )
    }

    if (uiState.showUpdateDialog) {
        AppUpdateDialog(
            state = updateState,
            currentVersion = uiState.appVersion,
            canInstallPackages = uiState.canInstallUpdates,
            onCheckAgain = menuViewModel::checkForUpdates,
            onDownload = menuViewModel::downloadUpdate,
            onCancelDownload = menuViewModel::cancelUpdateDownload,
            onInstall = menuViewModel::installUpdate,
            onRequestInstallPermission = menuViewModel::requestInstallPermissionFromUpdateDialog,
            onViewOnGitHub = menuViewModel::openUpdateReleasePage,
            onDismiss = menuViewModel::dismissUpdateDialog,
        )
    }
}

private data class UpdateMenuRowModel(
    val title: String,
    val sub: String,
    val chip: String,
    val tone: ChipTone,
)
