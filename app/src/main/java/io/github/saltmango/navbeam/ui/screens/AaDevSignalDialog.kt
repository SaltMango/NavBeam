package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.aa.AaDevSignalTuning
import io.github.saltmango.navbeam.aa.AaDrivingStatusPreset
import io.github.saltmango.navbeam.aa.AaGearPreset
import io.github.saltmango.navbeam.aa.ServiceDiscoveryResponse
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AaDevSignalDialog(
    tuning: AaDevSignalTuning,
    sessionActive: Boolean,
    onUpdate: (AaDevSignalTuning) -> Unit,
    onSendNow: () -> Unit,
    onSendNavFocus: (Boolean) -> Unit,
    onSendKey: (Int) -> Unit,
    onFocusCycle: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        title = {
            Text(
                text = "Dev · AA Driving & Signal Tuning",
                color = colors.textHi,
                fontFamily = GeistFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Driving status (DRIVING_STATUS)",
                    color = colors.textMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AaDrivingStatusPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = tuning.drivingStatus == preset,
                            onClick = { onUpdate(tuning.copy(drivingStatus = preset)) },
                            label = { Text(preset.label, fontSize = 11.sp) },
                        )
                    }
                }

                DevSwitchRow(
                    title = "Parking brake engaged",
                    sub = "Send ParkingBrakeData(isEngaged)",
                    checked = tuning.parkingBrakeEngaged,
                    onCheckedChange = { onUpdate(tuning.copy(parkingBrakeEngaged = it)) },
                )
                DevSwitchRow(
                    title = "Announce PARKING_BRAKE sensor",
                    sub = "Include in Service Discovery (restarts active session)",
                    checked = tuning.announceParkingBrake,
                    onCheckedChange = { onUpdate(tuning.copy(announceParkingBrake = it)) },
                )
                DevSwitchRow(
                    title = "Night mode",
                    sub = "Send NightModeEvent(isNightMode)",
                    checked = tuning.nightMode,
                    onCheckedChange = { onUpdate(tuning.copy(nightMode = it)) },
                )
                DevSwitchRow(
                    title = "Right-hand driver position",
                    sub = "DRIVER_POSITION_RIGHT in Service Discovery (restarts)",
                    checked = tuning.rightHandDrive,
                    onCheckedChange = { onUpdate(tuning.copy(rightHandDrive = it)) },
                )
                DevSwitchRow(
                    title = "Announce Speed / Gear / RPM sensors",
                    sub = "Include CAR_SPEED, GEAR, RPM in Service Discovery (restarts)",
                    checked = tuning.announceStopSignals,
                    onCheckedChange = { onUpdate(tuning.copy(announceStopSignals = it)) },
                )
                DevSwitchRow(
                    title = "Stopped (0 km/h speed)",
                    sub = "Send CAR_SPEED = 0 (off = 40 km/h)",
                    checked = tuning.speedZero,
                    onCheckedChange = { onUpdate(tuning.copy(speedZero = it)) },
                )
                DevSwitchRow(
                    title = "Engine not started (0 RPM)",
                    sub = "Send RPM = 0 (off = 1500 RPM)",
                    checked = tuning.rpmZero,
                    onCheckedChange = { onUpdate(tuning.copy(rpmZero = it)) },
                )
                Text(
                    text = "Gear (GEAR)",
                    color = colors.textMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AaGearPreset.entries.forEach { gear ->
                        FilterChip(
                            selected = tuning.gear == gear,
                            onClick = { onUpdate(tuning.copy(gear = gear)) },
                            label = { Text(gear.label, fontSize = 11.sp) },
                        )
                    }
                }

                Text(
                    text = if (sessionActive) "Live AAP Signals" else "Live AAP Signals (start AA session first)",
                    color = colors.textMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(onClick = onSendNow, enabled = sessionActive) {
                        Text("Push Sensors Now", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { onSendNavFocus(true) }, enabled = sessionActive) {
                        Text("Nav Focus: Projected", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { onSendNavFocus(false) }, enabled = sessionActive) {
                        Text("Nav Focus: Native", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = onFocusCycle, enabled = sessionActive) {
                        Text("Video Focus Cycle", fontSize = 11.sp)
                    }
                }

                Text(
                    text = "AAP Input Keys",
                    color = colors.textMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "Assistant" to ServiceDiscoveryResponse.KEY_ASSISTANT,
                        "Home" to ServiceDiscoveryResponse.KEY_HOME,
                        "Back" to ServiceDiscoveryResponse.KEY_BACK,
                        "Nav" to ServiceDiscoveryResponse.KEY_NAVIGATION,
                        "Enter" to ServiceDiscoveryResponse.KEY_ENTER,
                    ).forEach { (label, code) ->
                        OutlinedButton(onClick = { onSendKey(code) }, enabled = sessionActive) {
                            Text(label, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.primary)
            }
        },
    )
}

@Composable
private fun DevSwitchRow(
    title: String,
    sub: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = NavBeamTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = colors.textHi, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = colors.textLo, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
