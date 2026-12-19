package io.github.saltmango.navbeam.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Action
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Control
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Mode
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Slot
import io.github.saltmango.navbeam.ui.components.NavBeamCard
import io.github.saltmango.navbeam.ui.components.NavBeamDivider
import io.github.saltmango.navbeam.ui.components.NavBeamScreenHeader
import io.github.saltmango.navbeam.ui.components.NavBeamSegmentedControl
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import io.github.saltmango.navbeam.viewmodel.MenuViewModel

@Composable
fun JoystickScreen(
    menuViewModel: MenuViewModel,
    onBack: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val uiState by menuViewModel.uiState.collectAsState()
    val bindings = uiState.dashJoystick

    var tab by remember { mutableStateOf("Map") }
    var selected by remember { mutableStateOf(Control.LEFT) }
    var showPicker by remember { mutableStateOf(false) }
    var callMoment by remember { mutableStateOf("Ringing") }

    val mode = if (tab == "Media") Mode.MEDIA else Mode.MAP
    val slot = Slot(mode, selected)
    val locked = JoystickBindings.isLocked(slot)

    Column(modifier = Modifier.fillMaxSize()) {
        NavBeamScreenHeader(title = "Dash joystick", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBeamSegmentedControl(
                options = listOf("Map", "Media", "Call"),
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            if (tab == "Call") {
                NavBeamSegmentedControl(
                    options = listOf("Ringing", "In call"),
                    selected = callMoment,
                    onSelect = { callMoment = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Call controls take priority over Map and Media bindings while a call is active.",
                    color = colors.textMid,
                    fontSize = 13.sp,
                )
                NavBeamCard(modifier = Modifier.fillMaxWidth(), padding = 16.dp) {
                    val rows = if (callMoment == "Ringing") {
                        listOf(
                            "Up (0x06)" to "Answer call (when 'Answer calls from joystick' is on)",
                            "Down (0x07)" to "Reject call",
                        )
                    } else {
                        listOf(
                            "Down (0x07)" to "End call",
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEachIndexed { idx, (btn, desc) ->
                            if (idx > 0) NavBeamDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(btn, color = colors.textHi, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                Text(
                                    desc,
                                    color = colors.textMid,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.padding(start = 12.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Choose what each joystick tap does. Changes apply right away.",
                    color = colors.textMid,
                    fontSize = 13.sp,
                )

                DPadCross(
                    bindings = bindings,
                    mode = mode,
                    selected = selected,
                    onSelect = { selected = it },
                )

                SelectedControlCard(
                    slot = slot,
                    action = bindings[slot],
                    locked = locked,
                    onPick = { if (!locked) showPicker = true },
                )

                TextButton(
                    onClick = menuViewModel::resetDashJoystickBindings,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Reset to default", color = colors.primary)
                }
            }
        }
    }

    if (showPicker && !locked) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            containerColor = colors.surf1,
            title = {
                Text("${controlLabel(selected)} (${if (mode == Mode.MAP) "Map" else "Media"})", color = colors.textHi)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Action.entries.forEach { action ->
                        val active = bindings[slot] == action
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) colors.primaryTint else colors.surf1)
                                .clickable {
                                    menuViewModel.setDashJoystickBinding(slot, action)
                                    showPicker = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = action.label,
                                color = if (active) colors.primary else colors.textHi,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 14.sp,
                            )
                            if (active) {
                                Text("Selected", color = colors.primary, fontSize = 12.sp, fontFamily = GeistMonoFamily)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("Close", color = colors.textMid)
                }
            },
        )
    }
}

@Composable
private fun DPadCross(
    bindings: JoystickBindings,
    mode: Mode,
    selected: Control,
    onSelect: (Control) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DPadButton(bindings, mode, Control.UP, selected == Control.UP) { onSelect(Control.UP) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DPadButton(bindings, mode, Control.LEFT, selected == Control.LEFT) { onSelect(Control.LEFT) }
            DPadButton(bindings, mode, Control.CENTER, selected == Control.CENTER) { onSelect(Control.CENTER) }
            DPadButton(bindings, mode, Control.RIGHT, selected == Control.RIGHT) { onSelect(Control.RIGHT) }
        }
        DPadButton(bindings, mode, Control.DOWN, selected == Control.DOWN) { onSelect(Control.DOWN) }
    }
}

@Composable
private fun DPadButton(
    bindings: JoystickBindings,
    mode: Mode,
    control: Control,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val slot = Slot(mode, control)
    val locked = JoystickBindings.isLocked(slot)
    val valueText = when {
        locked && control == Control.CENTER -> "Media"
        locked -> "Back"
        else -> bindings[slot].shortLabel
    }

    Box(
        modifier = Modifier
            .size(width = 96.dp, height = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) colors.primaryTint else colors.surf1)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) colors.primary else colors.line,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = controlLabel(control),
                color = colors.textMid,
                fontSize = 11.sp,
                fontFamily = GeistMonoFamily,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = valueText,
                color = if (locked) colors.textMid else if (isSelected) colors.primary else colors.textHi,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SelectedControlCard(
    slot: Slot,
    action: Action,
    locked: Boolean,
    onPick: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    val (titleText, noteText) = when {
        !locked -> action.label to null
        slot.control == Control.CENTER -> "Dash switches to Media mode" to "Handled by the dash hardware."
        else -> "Dash Back / Exit navigation" to "Handled by the dash hardware."
    }

    NavBeamCard(
        modifier = Modifier.fillMaxWidth(),
        padding = 16.dp,
        onClick = if (locked) null else onPick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = controlLabel(slot.control),
                    color = colors.textHi,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (slot.mode == Mode.MAP) "MAP" else "MEDIA",
                    color = colors.textMid,
                    fontSize = 11.sp,
                    fontFamily = GeistMonoFamily,
                )
            }
            NavBeamDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(titleText, color = if (locked) colors.textMid else colors.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (!locked) {
                    Text("Change", color = colors.textMid, fontSize = 12.sp)
                }
            }
            if (noteText != null) {
                Text(noteText, color = colors.textMid, fontSize = 12.sp)
            }
        }
    }
}

private fun controlLabel(control: Control): String = when (control) {
    Control.LEFT -> "Left"
    Control.RIGHT -> "Right"
    Control.UP -> "Up"
    Control.DOWN -> "Down"
    Control.CENTER -> "Center"
}
