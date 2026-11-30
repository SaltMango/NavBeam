package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.voice.VoiceMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.*
import io.github.saltmango.navbeam.ui.theme.*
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
    val activeProfile by menuViewModel.activeProfile.collectAsState()
    val ctx = LocalContext.current

    var showQualityDialog by remember { mutableStateOf(false) }
    var showNavModeDialog by remember { mutableStateOf(false) }
    var showCustomConfigDialog by remember { mutableStateOf(false) }
    var showBikeNameDialog by remember { mutableStateOf(false) }
    var editingKeyMode by remember { mutableStateOf<MapProviderMode?>(null) }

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
            }

            NavBeamSection("Display Connection") {
                NavBeamRow(
                    icon = NavBeamIcons.Sync,
                    title = "Auto-connect on start",
                    sub = "Link when the bike is near",
                    trailingContent = {
                        NavBeamToggle(uiState.autoConnect) { menuViewModel.setAutoConnect(it) }
                    },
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

            NavBeamSection("Map & Routing API") {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                    NavBeamSegmentedControl(
                        options = MapProviderMode.entries.map { it.shortName },
                        selected = uiState.mapProviderMode.shortName,
                        onSelect = { selected ->
                            menuViewModel.setMapProviderMode(MapProviderMode.fromShortName(selected))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = when (uiState.mapProviderMode) {
                            MapProviderMode.DIRECTIONS -> "Google Directions API · Road & two-wheeler routing"
                            MapProviderMode.ROUTES -> "Google Routes API · v2 computeRoutes with traffic"
                            MapProviderMode.OSM -> "Offline OSM · 6 India Zones (Mapsforge & BRouter, zero API key)"
                        },
                        color = colors.textLo,
                        style = NavBeamTheme.typography.caption,
                        modifier = Modifier.padding(top = 8.dp, start = 2.dp),
                    )
                }
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                when (uiState.mapProviderMode) {
                    MapProviderMode.DIRECTIONS -> {
                        val hasKey = uiState.directionsApiKey.isNotBlank()
                        NavBeamRow(
                            icon = NavBeamIcons.Lock,
                            iconTone = if (hasKey) IconTone.Primary else IconTone.Alert,
                            title = "Directions API Key",
                            sub = if (hasKey) {
                                "Key: ${uiState.directionsApiKeyMasked} · Tap to edit"
                            } else {
                                "Not set · Tap to add Directions API key"
                            },
                            trailingContent = {
                                NavBeamChip(
                                    label = if (hasKey) "Set" else "Missing",
                                    tone = if (hasKey) ChipTone.Primary else ChipTone.Alert,
                                    dot = true,
                                )
                            },
                            onClick = { editingKeyMode = MapProviderMode.DIRECTIONS },
                        )
                    }
                    MapProviderMode.ROUTES -> {
                        val hasKey = uiState.routesApiKey.isNotBlank()
                        NavBeamRow(
                            icon = NavBeamIcons.Lock,
                            iconTone = if (hasKey) IconTone.Primary else IconTone.Alert,
                            title = "Routes API Key",
                            sub = if (hasKey) {
                                "Key: ${uiState.routesApiKeyMasked} · Tap to edit"
                            } else {
                                "Not set · Tap to add Routes API key"
                            },
                            trailingContent = {
                                NavBeamChip(
                                    label = if (hasKey) "Set" else "Missing",
                                    tone = if (hasKey) ChipTone.Primary else ChipTone.Alert,
                                    dot = true,
                                )
                            },
                            onClick = { editingKeyMode = MapProviderMode.ROUTES },
                        )
                    }
                    MapProviderMode.OSM -> {
                        val zoneCount = uiState.downloadedZones.size
                        NavBeamRow(
                            icon = NavBeamIcons.Download,
                            iconTone = if (zoneCount > 0) IconTone.Primary else IconTone.Alert,
                            title = "Offline India Zones",
                            sub = if (zoneCount > 0) {
                                "$zoneCount of ${IndiaZone.entries.size} zones ready · Tap to manage"
                            } else {
                                "No zones downloaded · Tap to download India map zones"
                            },
                            trailingContent = {
                                NavBeamChip(
                                    label = if (zoneCount > 0) "$zoneCount/${IndiaZone.entries.size}" else "Setup",
                                    tone = if (zoneCount > 0) ChipTone.Primary else ChipTone.Alert,
                                    dot = true,
                                )
                            },
                            onClick = { onNavigate("offline_maps") },
                        )
                    }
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
                    sub = "Allows joystick to pan the preview map",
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

            val lifecycleOwner = LocalLifecycleOwner.current
            fun answerGranted() = ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.ANSWER_PHONE_CALLS,
            ) == PackageManager.PERMISSION_GRANTED
            var callAnswerGranted by remember { mutableStateOf(answerGranted()) }
            DisposableEffect(lifecycleOwner) {
                val obs = LifecycleEventObserver { _, e ->
                    if (e == Lifecycle.Event.ON_RESUME) {
                        menuViewModel.refreshState()
                        callAnswerGranted = answerGranted()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }
            val callPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                callAnswerGranted = it
            }

            NavBeamSection("Alerts & Media") {
                NavBeamRow(
                    icon = NavBeamIcons.Zap,
                    title = "Now playing & calls on dash",
                    sub = if (uiState.mediaAccessGranted) "Enabled · song info + caller shown while riding"
                    else "Tap to allow notification access",
                    trailingContent = {
                        NavBeamChip(
                            label = if (uiState.mediaAccessGranted) "On" else "Enable",
                            tone = if (uiState.mediaAccessGranted) ChipTone.Primary else ChipTone.Off,
                            dot = true,
                        )
                    },
                    onClick = if (uiState.mediaAccessGranted) null else menuViewModel::openMediaAccessSettings,
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Answer calls from joystick",
                    sub = when {
                        uiState.joystickCallAnswer && callAnswerGranted -> "Enabled · UP answers, DOWN rejects"
                        uiState.joystickCallAnswer -> "Enabled via dialer notification · grant phone permission for fallback"
                        else -> "Disabled · enable to answer incoming calls from the dash"
                    },
                    trailingContent = {
                        NavBeamToggle(uiState.joystickCallAnswer) { enabled ->
                            menuViewModel.setJoystickCallAnswer(enabled)
                            if (enabled && !callAnswerGranted) {
                                callPermLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS)
                            }
                        }
                    },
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

    val activeEditMode = editingKeyMode
    if (activeEditMode != null && activeEditMode.requiresGoogleKey) {
        val currentKey = when (activeEditMode) {
            MapProviderMode.DIRECTIONS -> uiState.directionsApiKey
            MapProviderMode.ROUTES -> uiState.routesApiKey
            MapProviderMode.OSM -> ""
        }
        ApiKeyEditDialog(
            mode = activeEditMode,
            initialKey = currentKey,
            onSave = { newKey ->
                menuViewModel.saveApiKey(activeEditMode, newKey, alsoSelectMode = false)
                editingKeyMode = null
            },
            onDismiss = { editingKeyMode = null },
        )
    }
}
