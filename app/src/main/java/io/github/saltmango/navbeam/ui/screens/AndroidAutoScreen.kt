package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AndroidAuto
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.ChipTone
import io.github.saltmango.navbeam.ui.components.NavBeamButton
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamChip
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.NavBeamRow
import io.github.saltmango.navbeam.ui.components.NavBeamScreenHeader
import io.github.saltmango.navbeam.ui.components.NavBeamSection
import io.github.saltmango.navbeam.ui.components.NavBeamSegmentedControl
import io.github.saltmango.navbeam.ui.components.NavBeamToggle
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.AndroidAutoViewModel
import io.github.saltmango.navbeam.viewmodel.AppViewModel
import io.github.saltmango.navbeam.viewmodel.ConnStage
import io.github.saltmango.navbeam.viewmodel.DashUiState
import io.github.saltmango.navbeam.viewmodel.DashViewModel
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun AndroidAutoScreen(
    viewModel: AndroidAutoViewModel,
    dashViewModel: DashViewModel? = null,
    appViewModel: AppViewModel? = null,
    onOpenPreview: () -> Unit = {},
) {
    val colors = NavBeamTheme.colors
    val ctx = LocalContext.current
    val ui by viewModel.uiState.collectAsState()
    val mapStreamActive by viewModel.mapStreamActive.collectAsState()
    val dashUi by (dashViewModel?.ui ?: remember { MutableStateFlow(DashUiState()) }).collectAsState()
    val activeProfile by DashProfileRepository.activeProfile.collectAsState()

    var showHostDialog by remember { mutableStateOf(false) }
    var autoOpenSettingsPending by rememberSaveable { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (!granted) {
            Toast.makeText(ctx, "Microphone permission required for Gemini voice.", Toast.LENGTH_SHORT).show()
        }
    }

    val essentialDashPermissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
    }
    val requestedDashPermissions = remember {
        buildList {
            addAll(essentialDashPermissions)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    fun hasEssentialDashPermissions() = essentialDashPermissions.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        appViewModel?.refreshSystemReadiness()
        dashViewModel?.connect()
    }

    fun connectDashWithCheck() {
        val dv = dashViewModel ?: return
        val av = appViewModel
        if (av == null) {
            dv.connect()
            return
        }
        if (!av.isWifiEnabled()) {
            dv.connect()
            runCatching { ctx.startActivity(av.wifiPanelIntent()) }
            return
        }
        if (!hasEssentialDashPermissions()) {
            return
        }
        val intent = av.consumeBatteryExemptionPromptIfNeeded()
        if (intent != null) {
            val launched = runCatching { batteryLauncher.launch(intent) }.isSuccess
            if (!launched) dv.connect()
        } else {
            dv.connect()
        }
    }

    val dashPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val essentialOk = essentialDashPermissions.all { results[it] == true }
        if (essentialOk) connectDashWithCheck()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        viewModel.refresh()
        viewModel.dialSoon()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refresh()
                viewModel.dialSoon()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openAndroidAutoSettings() {
        val opened = AndroidAuto.openSettings(ctx)
        if (opened == AndroidAuto.Opened.NOTHING) {
            Toast.makeText(ctx, "Could not open Android Auto settings.", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(ui.connectionState, ui.serverOff, autoOpenSettingsPending, ui.gearheadInstalled) {
        when (ui.connectionState) {
            AaConnectionState.WAITING_FOR_SERVER -> {
                if (autoOpenSettingsPending && ui.serverOff && ui.gearheadInstalled) {
                    autoOpenSettingsPending = false
                    Toast.makeText(
                        ctx,
                        "Enable Developer options → Start head unit server",
                        Toast.LENGTH_LONG,
                    ).show()
                    openAndroidAutoSettings()
                } else if (!ui.serverOff) {
                    autoOpenSettingsPending = false
                }
            }
            AaConnectionState.CONNECTED,
            AaConnectionState.PROJECTING,
            AaConnectionState.IDLE,
            AaConnectionState.ERROR,
            -> {
                autoOpenSettingsPending = false
            }
            AaConnectionState.CONNECTING -> Unit
        }
    }

    val (badgeLabel, badgeTone) = when (ui.connectionState) {
        AaConnectionState.PROJECTING -> "Live" to ChipTone.Primary
        AaConnectionState.CONNECTED -> "Connected" to ChipTone.Primary
        AaConnectionState.CONNECTING -> "Connecting" to ChipTone.Warn
        AaConnectionState.WAITING_FOR_SERVER -> "Waiting" to ChipTone.Warn
        AaConnectionState.ERROR -> "Error" to ChipTone.Off
        AaConnectionState.IDLE -> "Idle" to ChipTone.Off
    }

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(title = "Android Auto")

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val aaLiveOrConnected = ui.connectionState == AaConnectionState.CONNECTED ||
                ui.connectionState == AaConnectionState.PROJECTING
            val isDashConnected = dashUi.stage == ConnStage.CONNECTED || dashUi.stage == ConnStage.STREAMING
            val isDashSearching = dashUi.stage == ConnStage.WIFI || dashUi.stage == ConnStage.AUTH
            val blockedByMapStream = !ui.isActive && mapStreamActive

            // Unified Connection Hub card combining Android Auto + Motorcycle Dash link.
            NavBeamCard(
                glow = aaLiveOrConnected || isDashConnected,
                padding = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Android Auto status & primary controls.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (aaLiveOrConnected) colors.primaryTint else colors.surf2)
                                    .border(
                                        1.dp,
                                        if (aaLiveOrConnected) colors.primaryTint2 else colors.line,
                                        RoundedCornerShape(12.dp),
                                    ),
                            ) {
                                Icon(
                                    imageVector = NavBeamIcons.Dash,
                                    contentDescription = null,
                                    tint = if (aaLiveOrConnected) colors.primary else colors.textMid,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Android Auto",
                                    color = colors.textHi,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = GeistFamily,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        !ui.gearheadInstalled -> "Android Auto app not installed"
                                        ui.errorMessage != null -> ui.errorMessage!!
                                        blockedByMapStream -> "Stop Map Stream before starting"
                                        else -> ui.statusDetail
                                    },
                                    color = if (ui.errorMessage != null || blockedByMapStream) colors.warn else colors.textLo,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontFamily = GeistFamily,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NavBeamChip(label = badgeLabel, tone = badgeTone, dot = true)
                        }

                        if (ui.connectionState == AaConnectionState.WAITING_FOR_SERVER && ui.serverOff && ui.gearheadInstalled) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.warnTint)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    text = "Open Developer options → tap \"Start head unit server\" in Android Auto settings, then return here.",
                                    color = colors.warn,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontFamily = GeistFamily,
                                )
                            }
                        }

                        when (ui.connectionState) {
                            AaConnectionState.CONNECTED,
                            AaConnectionState.PROJECTING,
                            -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    NavBeamButton(
                                        label = if (ui.connectionState == AaConnectionState.PROJECTING) {
                                            "Open Live Screen"
                                        } else {
                                            "Open Preview"
                                        },
                                        onClick = onOpenPreview,
                                        variant = BtnVariant.Primary,
                                        size = BtnSize.Md,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(NavBeamTheme.shapes.button)
                                            .background(colors.alertTint)
                                            .border(1.dp, colors.alert.copy(alpha = 0.25f), NavBeamTheme.shapes.button)
                                            .clickable(onClick = viewModel::stop),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = "Stop",
                                            tint = colors.alert,
                                            modifier = Modifier.size(21.dp),
                                        )
                                    }
                                }
                            }
                            AaConnectionState.CONNECTING,
                            AaConnectionState.WAITING_FOR_SERVER,
                            -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Button(
                                        onClick = viewModel::dialSoon,
                                        shape = NavBeamTheme.shapes.button,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.surf2,
                                            contentColor = colors.textHi,
                                        ),
                                        contentPadding = PaddingValues(vertical = 12.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.primary,
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Text(
                                            text = if (ui.connectionState == AaConnectionState.CONNECTING) "Connecting…" else "Retry Now",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = GeistFamily,
                                        )
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(NavBeamTheme.shapes.button)
                                            .background(colors.alertTint)
                                            .border(1.dp, colors.alert.copy(alpha = 0.25f), NavBeamTheme.shapes.button)
                                            .clickable(onClick = viewModel::stop),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = "Stop",
                                            tint = colors.alert,
                                            modifier = Modifier.size(21.dp),
                                        )
                                    }
                                }
                            }
                            AaConnectionState.IDLE,
                            AaConnectionState.ERROR,
                            -> {
                                if (mapStreamActive) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        NavBeamButton(
                                            label = "Stop Stream First",
                                            onClick = {},
                                            enabled = false,
                                            variant = BtnVariant.Ghost,
                                            size = BtnSize.Md,
                                            modifier = Modifier.weight(1f),
                                        )
                                        NavBeamButton(
                                            label = "Stop Map Stream",
                                            onClick = viewModel::stopMapStream,
                                            variant = BtnVariant.Danger,
                                            size = BtnSize.Md,
                                        )
                                    }
                                } else {
                                    NavBeamButton(
                                        label = "Start Android Auto",
                                        onClick = {
                                            autoOpenSettingsPending = true
                                            viewModel.start()
                                        },
                                        enabled = ui.gearheadInstalled,
                                        variant = BtnVariant.Primary,
                                        size = BtnSize.Md,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    // Integrated compact Motorcycle Dash row inside the same card.
                    if (dashViewModel != null) {
                        NavBeamDivider()
                        val dashStatusText = when (dashUi.stage) {
                            ConnStage.STREAMING -> if (ui.streamingToDash) "Streaming Android Auto" else "Streaming Live Map"
                            ConnStage.CONNECTED -> "Connected to bike"
                            ConnStage.WIFI, ConnStage.AUTH -> "Searching for dash…"
                            ConnStage.ERROR -> dashUi.errorMessage ?: "Connection failed"
                            ConnStage.OFFLINE -> if (activeProfile.isConfigured) "Offline" else "Set up profile on Home"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        when {
                                            isDashConnected -> colors.primaryTint
                                            isDashSearching -> colors.warnTint
                                            else -> colors.surf2
                                        },
                                    ),
                            ) {
                                Icon(
                                    imageVector = if (isDashConnected) NavBeamIcons.Motor else NavBeamIcons.Wifi,
                                    contentDescription = null,
                                    tint = when {
                                        isDashConnected -> colors.primary
                                        isDashSearching -> colors.warn
                                        else -> colors.textLo
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Motorcycle Dash",
                                    color = colors.textHi,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFamily = GeistFamily,
                                )
                                Text(
                                    text = dashStatusText,
                                    color = when {
                                        isDashConnected -> colors.primary
                                        dashUi.stage == ConnStage.ERROR || isDashSearching -> colors.warn
                                        else -> colors.textLo
                                    },
                                    fontSize = 11.5.sp,
                                    fontFamily = GeistFamily,
                                )
                            }
                            if (dashUi.stage == ConnStage.OFFLINE || dashUi.stage == ConnStage.ERROR) {
                                NavBeamButton(
                                    label = "Connect to Dash",
                                    onClick = {
                                        if (appViewModel != null && !appViewModel.isWifiEnabled()) {
                                            dashViewModel.connect()
                                            runCatching { ctx.startActivity(appViewModel.wifiPanelIntent()) }
                                        } else if (hasEssentialDashPermissions()) {
                                            connectDashWithCheck()
                                        } else {
                                            dashPermLauncher.launch(requestedDashPermissions)
                                        }
                                    },
                                    enabled = activeProfile.isConfigured,
                                    variant = BtnVariant.Secondary,
                                    size = BtnSize.Sm,
                                )
                            } else {
                                NavBeamButton(
                                    label = if (isDashConnected) "Disconnect" else "Cancel",
                                    onClick = { dashViewModel.disconnect() },
                                    variant = if (isDashConnected) BtnVariant.Danger else BtnVariant.Ghost,
                                    size = BtnSize.Sm,
                                )
                            }
                        }
                    }

                    // Muted footer strip for AA settings and advanced host config.
                    NavBeamDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surf2)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = ::openAndroidAutoSettings,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "AA Settings",
                                color = colors.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = GeistFamily,
                            )
                        }
                        TextButton(
                            onClick = { showHostDialog = true },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Edit server",
                                color = colors.textLo,
                                fontSize = 12.sp,
                                fontFamily = GeistFamily,
                            )
                        }
                    }
                }
            }

            // Dedicated screen launcher.
            NavBeamSection("Preview & Framing") {
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Android Auto screen",
                    sub = when (ui.connectionState) {
                        AaConnectionState.PROJECTING -> "Live 800×480 feed · open preview & mask"
                        AaConnectionState.CONNECTED -> "Connected · open preview & fit"
                        else -> "View, mask, and frame the picture"
                    },
                    trailingContent = {
                        NavBeamChip(
                            label = if (ui.connectionState == AaConnectionState.PROJECTING) "Live" else "Open",
                            tone = if (ui.connectionState == AaConnectionState.PROJECTING) ChipTone.Primary else ChipTone.Off,
                            dot = ui.connectionState == AaConnectionState.PROJECTING,
                        )
                    },
                    onClick = onOpenPreview,
                )
            }

            NavBeamSection("Display Density (DPI)", contentPadding = 14.dp) {
                val options = AaFitDefaults.DENSITIES.map { it.toString() }
                val selected = AaFitDefaults.allowedDensity(ui.config.density).toString()
                NavBeamSegmentedControl(
                    options = options,
                    selected = selected,
                    onSelect = { viewModel.setDensity(it.toInt()) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            NavBeamSection("Audio & Voice") {
                NavBeamRow(
                    icon = NavBeamIcons.Zap,
                    title = "Audio forwarding",
                    sub = if (ui.config.audioForwarding) {
                        "Forward media & guidance audio to phone/headset (next session)"
                    } else {
                        "Keep audio on phone / Bluetooth headset"
                    },
                    trailingContent = {
                        NavBeamToggle(ui.config.audioForwarding) { viewModel.setAudioForwarding(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Gemini microphone",
                    sub = when {
                        ui.config.geminiMic && micGranted -> "Enabled · voice input allowed (next session)"
                        ui.config.geminiMic -> "Requires microphone permission"
                        else -> "Disabled · microphone stays closed"
                    },
                    trailingContent = {
                        NavBeamToggle(ui.config.geminiMic) { enabled ->
                            viewModel.setGeminiMic(enabled)
                            if (enabled && !micGranted) {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                )
            }

            NavBeamSection("Vehicle & Channels") {
                NavBeamRow(
                    icon = NavBeamIcons.Dash,
                    title = "Motorcycle vehicle profile",
                    sub = "Announce motorcycle type on the next Android Auto session",
                    trailingContent = {
                        NavBeamToggle(ui.config.motorcycle) { viewModel.setMotorcycle(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Navi,
                    title = "Navigation guidance",
                    sub = "Receive turn-by-turn maneuvers for the dash ring",
                    trailingContent = {
                        NavBeamToggle(ui.config.navChannel) { viewModel.setNavChannel(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Zap,
                    title = "Media metadata",
                    sub = "Forward now-playing song info to the dash",
                    trailingContent = {
                        NavBeamToggle(ui.config.mediaChannel) { viewModel.setMediaChannel(it) }
                    },
                )
                NavBeamDivider(Modifier.padding(horizontal = 6.dp))
                NavBeamRow(
                    icon = NavBeamIcons.Bt,
                    title = "Phone call status",
                    sub = "Forward caller ID and call state to the dash",
                    trailingContent = {
                        NavBeamToggle(ui.config.phoneChannel) { viewModel.setPhoneChannel(it) }
                    },
                )
            }
        }
    }

    if (showHostDialog) {
        var hostText by remember { mutableStateOf(ui.config.host) }
        var portText by remember { mutableStateOf(ui.config.port.toString()) }
        AlertDialog(
            onDismissRequest = { showHostDialog = false },
            containerColor = colors.surf1,
            title = { Text("Head Unit Server", color = colors.textHi) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = hostText,
                        onValueChange = { hostText = it },
                        label = { Text("Host / IP") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Port (default 5277)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 5277
                        viewModel.setHostAndPort(hostText.trim().ifBlank { "127.0.0.1" }, port)
                        showHostDialog = false
                    },
                ) {
                    Text("Save", color = colors.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showHostDialog = false }) {
                    Text("Cancel", color = colors.textMid)
                }
            },
        )
    }
}
