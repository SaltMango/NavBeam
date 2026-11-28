package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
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
                    "Balanced" to "Balanced performance and battery (4 fps / 2 fps)",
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
                    text = "Configure the desired frame rate (1-8 fps) and H.264 bitrate (100-1200 Kbps) for each speed profile.",
                    color = colors.textLo,
                    fontSize = 12.sp,
                )

                CustomProfileSliders("Highway Speed", fpsHighway, bitHighway, 1200, { fpsHighway = it }, { bitHighway = it })
                CustomProfileSliders("City Cruise", fpsCity, bitCity, 1200, { fpsCity = it }, { bitCity = it })
                CustomProfileSliders("Slow / Crawling", fpsSlow, bitSlow, 1200, { fpsSlow = it }, { bitSlow = it })
                CustomProfileSliders("Stopped / Standstill", fpsStopped, bitStopped, 1200, { fpsStopped = it }, { bitStopped = it })
                CustomProfileSliders("Cornering / Turns", fpsCornering, bitCornering, 1200, { fpsCornering = it }, { bitCornering = it })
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
fun ApiKeyEditDialog(
    mode: MapProviderMode,
    initialKey: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var apiKeyValue by remember(mode, initialKey) { mutableStateOf(TextFieldValue(initialKey)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSave(apiKeyValue.text) }) {
                Text("Save", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("${mode.displayName} Key", color = colors.textHi) },
        text = {
            Column {
                val instructions = when (mode) {
                    MapProviderMode.DIRECTIONS ->
                        "Paste your Google Cloud API key for Directions mode. Enable Directions API, Maps SDK for Android, and Places API in Google Cloud Console."
                    MapProviderMode.ROUTES ->
                        "Paste your Google Cloud API key for Routes mode. Enable Routes API (routes.googleapis.com), Maps SDK for Android, and Places API in Google Cloud Console."
                    MapProviderMode.OSM -> ""
                }
                Text(
                    text = instructions,
                    color = colors.textLo,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = apiKeyValue,
                    onValueChange = { apiKeyValue = it },
                    label = { Text("${mode.displayName} Key") },
                    placeholder = { Text("AIzaSy...") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        containerColor = colors.surf1,
    )
}

@Composable
fun OsmInfoDialog(
    onSwitchToDirections: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("OK", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onSwitchToDirections) {
                Text("Switch to Directions", color = colors.textMid)
            }
        },
        title = { Text("OpenStreetMap (Coming Soon)", color = colors.textHi) },
        text = {
            Text(
                text = "OpenStreetMap mode will support keyless MapLibre basemaps and open OSRM/Valhalla routing without a Google API key. Switch to Directions API or Routes API for active maps and routing today.",
                color = colors.textLo,
                fontSize = 12.5.sp,
            )
        },
        containerColor = colors.surf1,
    )
}
