package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.saltmango.navbeam.system.osm.OsmAttribution
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.components.BtnSize
import io.github.saltmango.navbeam.ui.components.BtnVariant
import io.github.saltmango.navbeam.ui.components.NavBeamButton
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.DashViewModel

@Composable
fun StreamQualityDialog(
    currentQuality: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Stream quality", color = colors.textHi) },
        text = {
            Column {
                Text(
                    text = "Adjust video streaming quality. Higher quality looks smoother but uses more battery.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                listOf(
                    "Max" to "Max performance and frame rate (8 fps / 4 fps)",
                    "Smooth" to "Smooth pace (400 kbps · 6 fps / 3 fps)",
                    "Balanced" to "Balanced performance and battery (4 fps / 2 fps)",
                    "RE Stock" to "Official RE APK values (200/100/600 kbps · 4 fps / 2 fps)",
                    "Battery Saver" to "Conserves battery, lower frame rate (2 fps / 1 fps)",
                    "Custom" to "Configure custom frame rates and bitrates",
                ).forEach { (quality, desc) ->
                    val isSelected = quality == currentQuality
                    val bg = if (isSelected) colors.primaryTint else colors.surf2.copy(alpha = 0.4f)
                    val borderStroke = if (isSelected) BorderStroke(1.5.dp, colors.primary) else null

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg)
                            .let {
                                if (borderStroke != null) it.border(borderStroke, RoundedCornerShape(10.dp)) else it
                            }
                            .clickable { onSelect(quality) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = quality,
                                color = if (isSelected) colors.primary else colors.textHi,
                                fontSize = 14.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                fontFamily = GeistFamily,
                            )
                            Text(
                                text = desc,
                                color = colors.textLo,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun NavModeDialog(
    currentMode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Navigation mode", color = colors.textHi) },
        text = {
            Column {
                Text(
                    text = "Select how guidance is displayed on the dash. Arrow mode saves phone battery.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                listOf(
                    "Map" to "Streams full map video to dash screen",
                    "Arrow" to "Turn-by-turn direction arrows only",
                ).forEach { (mode, desc) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(mode) }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode,
                                color = if (mode == currentMode) colors.primary else colors.textHi,
                                fontSize = 14.5.sp,
                                fontWeight = if (mode == currentMode) FontWeight.SemiBold else FontWeight.Normal,
                                fontFamily = GeistFamily,
                            )
                            Text(
                                text = desc,
                                color = colors.textLo,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (mode == currentMode) {
                            Icon(
                                imageVector = NavBeamIcons.Check,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun CustomConfigDialog(
    dashViewModel: DashViewModel,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var fpsHighway by remember { mutableStateOf(dashViewModel.getCustomFps("HIGHWAY")) }
    var bitHighway by remember { mutableStateOf(dashViewModel.getCustomBitrate("HIGHWAY")) }
    var fpsCity by remember { mutableStateOf(dashViewModel.getCustomFps("CITY")) }
    var bitCity by remember { mutableStateOf(dashViewModel.getCustomBitrate("CITY")) }
    var fpsSlow by remember { mutableStateOf(dashViewModel.getCustomFps("SLOW")) }
    var bitSlow by remember { mutableStateOf(dashViewModel.getCustomBitrate("SLOW")) }
    var fpsStopped by remember { mutableStateOf(dashViewModel.getCustomFps("STOPPED")) }
    var bitStopped by remember { mutableStateOf(dashViewModel.getCustomBitrate("STOPPED")) }
    var fpsCornering by remember { mutableStateOf(dashViewModel.getCustomFps("CORNERING")) }
    var bitCornering by remember { mutableStateOf(dashViewModel.getCustomBitrate("CORNERING")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    dashViewModel.setCustomFps("HIGHWAY", fpsHighway)
                    dashViewModel.setCustomBitrate("HIGHWAY", bitHighway)
                    dashViewModel.setCustomFps("CITY", fpsCity)
                    dashViewModel.setCustomBitrate("CITY", bitCity)
                    dashViewModel.setCustomFps("SLOW", fpsSlow)
                    dashViewModel.setCustomBitrate("SLOW", bitSlow)
                    dashViewModel.setCustomFps("STOPPED", fpsStopped)
                    dashViewModel.setCustomBitrate("STOPPED", bitStopped)
                    dashViewModel.setCustomFps("CORNERING", fpsCornering)
                    dashViewModel.setCustomBitrate("CORNERING", bitCornering)
                    onDismiss()
                },
            ) {
                Text("Save", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Custom Quality Config", color = colors.textHi) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Configure the desired frame rate (1-8 fps) and H.264 bitrate (100-2000 Kbps) for each speed profile.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                )

                CustomProfileSliders("Highway Speed", fpsHighway, bitHighway, 2000, { fpsHighway = it }, { bitHighway = it })
                CustomProfileSliders("City Cruise", fpsCity, bitCity, 2000, { fpsCity = it }, { bitCity = it })
                CustomProfileSliders("Slow / Crawling", fpsSlow, bitSlow, 2000, { fpsSlow = it }, { bitSlow = it })
                CustomProfileSliders("Stopped / Standstill", fpsStopped, bitStopped, 2000, { fpsStopped = it }, { bitStopped = it })
                CustomProfileSliders("Cornering / Turns", fpsCornering, bitCornering, 2000, { fpsCornering = it }, { bitCornering = it })
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
private fun CustomProfileSliders(
    title: String,
    fps: Int,
    bitrate: Int,
    maxBitrate: Int,
    onFpsChange: (Int) -> Unit,
    onBitrateChange: (Int) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, color = colors.textHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = GeistFamily)
        Spacer(Modifier.height(8.dp))
        Text("Frame Rate: $fps fps", color = colors.textMid, fontSize = 11.5.sp, fontFamily = GeistFamily)
        Slider(
            value = fps.toFloat(),
            onValueChange = { onFpsChange(Math.round(it)) },
            valueRange = 1f..8f,
            steps = 6,
            colors = SliderDefaults.colors(thumbColor = colors.primary, activeTrackColor = colors.primary),
        )
        Text("Bitrate: $bitrate Kbps", color = colors.textMid, fontSize = 11.5.sp, fontFamily = GeistFamily)
        Slider(
            value = bitrate.toFloat(),
            onValueChange = { onBitrateChange(Math.round(it)) },
            valueRange = 100f..maxBitrate.toFloat(),
            steps = ((maxBitrate - 100) / 100) - 1,
            colors = SliderDefaults.colors(thumbColor = colors.primary, activeTrackColor = colors.primary),
        )
    }
}

@Composable
fun BikeNameDialog(
    initialName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var bikeNameValue by remember(initialName) { mutableStateOf(TextFieldValue(initialName)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSave(bikeNameValue.text) }) {
                Text("Save", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Bike Name", color = colors.textHi) },
        text = {
            OutlinedTextField(
                value = bikeNameValue,
                onValueChange = { bikeNameValue = it },
                label = { Text("Name") },
                placeholder = { Text("My Bike") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun DashWifiCredentialsDialog(
    initialSsid: String,
    initialPrefix: String,
    initialPassword: String,
    defaultPrefix: String,
    onSave: (ssid: String, prefix: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var ssidValue by remember(initialSsid) { mutableStateOf(TextFieldValue(initialSsid)) }
    var prefixValue by remember(initialPrefix) { mutableStateOf(TextFieldValue(initialPrefix)) }
    var passwordValue by remember(initialPassword) { mutableStateOf(TextFieldValue(initialPassword)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSave(ssidValue.text, prefixValue.text, passwordValue.text) }) {
                Text("Save", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Dash Wi-Fi", color = colors.textHi) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Enter your dash's exact SSID (e.g. RE_...) or leave SSID blank to auto-discover by prefix.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = ssidValue,
                    onValueChange = { ssidValue = it },
                    label = { Text("Wi-Fi SSID (optional)") },
                    placeholder = { Text("RE_AB12_345678") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = prefixValue,
                    onValueChange = { prefixValue = it },
                    label = { Text("Discovery prefix") },
                    placeholder = { Text(defaultPrefix.ifBlank { "RE_" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passwordValue,
                    onValueChange = { passwordValue = it },
                    label = { Text("Password") },
                    placeholder = { Text("12345678") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun DataAttributionDialog(
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.primary)
            }
        },
        title = {
            Text(
                text = "Data & Open-Source Licenses",
                color = colors.textHi,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = OsmAttribution.FULL,
                    color = colors.textMid,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    fontFamily = GeistFamily,
                )
                Text(
                    text = "Offline map bundles, POI indexes, and routing grids are derived from OpenStreetMap and licensed under ODbL 1.0.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontFamily = GeistFamily,
                )
                OsmAttribution.detailLinks.forEach { (label, url) ->
                    Text(
                        text = label,
                        color = colors.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = GeistFamily,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { runCatching { uriHandler.openUri(url) } }
                            .padding(vertical = 2.dp),
                    )
                }
            }
        },
        containerColor = colors.surf1,
    )
}

/**
 * Prominent in-app disclosure shown before redirecting the rider to Android's Notification Access
 * settings for [io.github.saltmango.navbeam.media.NavBeamNotificationListener].
 */
@Composable
fun NotificationAccessDisclosureDialog(
    isGranted: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val dialogShape = RoundedCornerShape(24.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .shadow(
                    elevation = 24.dp,
                    shape = dialogShape,
                    ambientColor = colors.shadow,
                    spotColor = colors.shadow,
                )
                .clip(dialogShape)
                .background(colors.surf1)
                .border(1.dp, colors.line, dialogShape),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(colors.primaryTint)
                        .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.Bell,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(21.dp),
                    )
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Notification access",
                        color = colors.textHi,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = GeistFamily,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isGranted) "Currently enabled" else "Optional dash media & call alerts",
                        color = colors.textLo,
                        fontSize = 12.sp,
                        fontFamily = GeistFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(8.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.surf2)
                        .border(1.dp, colors.line, CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.X,
                        contentDescription = "Close",
                        tint = colors.textMid,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            NavBeamDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Text(
                    text = "NavBeam requests Notification access solely to show media and call overlays on your connected dash while riding.",
                    color = colors.textMid,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontFamily = GeistFamily,
                )

                DisclosureBullet(
                    title = "Media playback",
                    body = "Reads active track title, artist, album, and artwork from your music player to display now-playing info on the dash.",
                )
                DisclosureBullet(
                    title = "Incoming & active calls",
                    body = "Reads call notifications (caller name and answer/decline actions) so incoming calls can be shown on the dash.",
                )
                DisclosureBullet(
                    title = "On-device only",
                    body = "Messages, emails, and all other notifications are ignored. Nothing is stored to disk or sent off your device, and you can revoke access anytime in Android Settings.",
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            ) {
                NavBeamButton(
                    label = if (isGranted) "Open Settings" else "Continue to Settings",
                    icon = NavBeamIcons.OpenInNew,
                    variant = BtnVariant.Primary,
                    size = BtnSize.Md,
                    onClick = onConfirm,
                    modifier = Modifier.fillMaxWidth(),
                )
                NavBeamButton(
                    label = if (isGranted) "Close" else "Not now",
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DisclosureBullet(
    title: String,
    body: String,
) {
    val colors = NavBeamTheme.colors
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surf2.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = title,
            color = colors.textHi,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
        )
        Text(
            text = body,
            color = colors.textMid,
            fontSize = 12.sp,
            lineHeight = 17.5.sp,
            fontFamily = GeistFamily,
        )
    }
}
