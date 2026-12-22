package io.github.saltmango.navbeam.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AndroidAuto
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.ChipTone
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamChip
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.NavBeamRow
import io.github.saltmango.navbeam.ui.components.NavBeamScreenHeader
import io.github.saltmango.navbeam.ui.components.NavBeamSection
import io.github.saltmango.navbeam.ui.components.NavBeamSegmentedControl
import io.github.saltmango.navbeam.ui.components.NavBeamToggle
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.AndroidAutoViewModel

@Composable
fun AndroidAutoScreen(
    viewModel: AndroidAutoViewModel,
    onOpenPreview: () -> Unit = {},
) {
    val colors = NavBeamTheme.colors
    val ctx = LocalContext.current
    val ui by viewModel.uiState.collectAsState()
    val mapStreamActive by viewModel.mapStreamActive.collectAsState()

    var showHostDialog by remember { mutableStateOf(false) }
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
            // Sleek hero connection card.
            NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 18.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (ui.connectionState == AaConnectionState.CONNECTED ||
                                        ui.connectionState == AaConnectionState.PROJECTING
                                    ) {
                                        colors.primaryTint
                                    } else {
                                        colors.surf2
                                    },
                                ),
                        ) {
                            Icon(
                                imageVector = NavBeamIcons.Dash,
                                contentDescription = null,
                                tint = if (ui.connectionState == AaConnectionState.CONNECTED ||
                                    ui.connectionState == AaConnectionState.PROJECTING
                                ) {
                                    colors.primary
                                } else {
                                    colors.textMid
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Android Auto Receiver",
                                color = colors.textHi,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (ui.gearheadInstalled) {
                                    "v${ui.gearheadVersion ?: "—"} · ${ui.config.host}:${ui.config.port}"
                                } else {
                                    "Android Auto not installed"
                                },
                                color = colors.textLo,
                                fontSize = 11.5.sp,
                                fontFamily = GeistMonoFamily,
                            )
                        }
                        NavBeamChip(label = badgeLabel, tone = badgeTone, dot = true)
                    }

                    val blockedByMapStream = !ui.isActive && mapStreamActive
                    Text(
                        text = when {
                            ui.errorMessage != null -> ui.errorMessage!!
                            blockedByMapStream -> "Map Stream is active. Stop Map Stream before starting Android Auto."
                            else -> ui.statusDetail
                        },
                        color = if (ui.errorMessage != null || blockedByMapStream) colors.warn else colors.textMid,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    )

                    when (ui.connectionState) {
                        AaConnectionState.CONNECTED,
                        AaConnectionState.PROJECTING,
                        -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = onOpenPreview,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primary,
                                        contentColor = colors.onPrimary,
                                    ),
                                    contentPadding = PaddingValues(vertical = 13.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = if (ui.connectionState == AaConnectionState.PROJECTING) "Open Live Screen" else "Open Preview",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.surf2),
                                ) {
                                    androidx.compose.material3.IconButton(onClick = viewModel::stop) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = "Stop",
                                            tint = colors.alert,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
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
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.surf2,
                                        contentColor = colors.textMid,
                                    ),
                                    contentPadding = PaddingValues(vertical = 13.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.primary,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = if (ui.connectionState == AaConnectionState.CONNECTING) "Connecting…" else "Retry Now",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.surf2),
                                ) {
                                    androidx.compose.material3.IconButton(onClick = viewModel::stop) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = "Stop",
                                            tint = colors.alert,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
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
                                    Button(
                                        onClick = viewModel::start,
                                        enabled = false,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.primary,
                                            contentColor = colors.onPrimary,
                                        ),
                                        contentPadding = PaddingValues(vertical = 13.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = "Stop Stream First",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Button(
                                        onClick = viewModel::stopMapStream,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.alertTint,
                                            contentColor = colors.alert,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Stop Map Stream",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            } else {
                                Button(
                                    onClick = viewModel::start,
                                    enabled = ui.gearheadInstalled,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primary,
                                        contentColor = colors.onPrimary,
                                    ),
                                    contentPadding = PaddingValues(vertical = 13.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Start Android Auto", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = ::openAndroidAutoSettings,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Open Android Auto settings",
                                color = colors.primary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        TextButton(
                            onClick = { showHostDialog = true },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Edit server",
                                color = colors.textMid,
                                fontSize = 12.5.sp,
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
