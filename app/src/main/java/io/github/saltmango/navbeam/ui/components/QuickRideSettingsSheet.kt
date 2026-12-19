package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.ui.NavBeamIcons
import io.github.saltmango.navbeam.ui.theme.GeistFamily
import io.github.saltmango.navbeam.ui.theme.GeistMonoFamily
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme
import kotlin.math.roundToInt

private val RouteColorPresets = listOf(
    "Laser Purple" to "#BF00FF",
    "Acid Pink" to "#FF007F",
    "Fuchsia" to "#FF00FF",
    "Black" to "#000000",
    "Default Blue" to "#4285F4",
    "Custom" to "#808080",
)

fun resolveRouteColor(
    routeColorName: String,
    customRouteColorHex: String,
    fallback: Color,
): Color {
    val hex = when (routeColorName) {
        "Laser Purple" -> "#BF00FF"
        "Acid Pink" -> "#FF007F"
        "Fuchsia" -> "#FF00FF"
        "Black" -> "#000000"
        "Default Blue" -> "#4285F4"
        else -> customRouteColorHex
    }
    return try {
        val cleanHex = hex.trim().removePrefix("#")
        val longVal = cleanHex.toLong(16)
        val fullHex = if (cleanHex.length <= 6) 0xFF000000 or longVal else longVal
        Color(fullHex)
    } catch (_: Exception) {
        fallback
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRideSettingsSheet(
    navMode: String,
    headingUp: Boolean,
    streamQuality: String,
    keepAwake: Boolean,
    routeColorName: String,
    customRouteColorHex: String,
    routeLineWidth: Float,
    routeLineAnimated: Boolean = true,
    showNavModeControl: Boolean,
    onNavModeChange: (String) -> Unit = {},
    onToggleHeadingUp: () -> Unit,
    onStreamQualityChange: (String) -> Unit,
    onRouteColorSelect: (String) -> Unit,
    onCustomRouteColorSave: (String) -> Unit,
    onRouteLineWidthChange: (Float) -> Unit,
    onRouteLineAnimatedChange: (Boolean) -> Unit = {},
    onKeepAwakeChange: (Boolean) -> Unit,
    routeOptions: RouteOptions = RouteOptions(),
    showRouteAvoidControls: Boolean = false,
    onTravelModeChange: (RouteTravelMode) -> Unit = {},
    onAvoidTollsChange: (Boolean) -> Unit = {},
    onAvoidHighwaysChange: (Boolean) -> Unit = {},
    onAvoidFerriesChange: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var showColorPickerDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surf1,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.line2),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Quick Ride Settings",
                    color = colors.textHi,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = GeistFamily,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.surf2)
                        .clickable(role = Role.Button, onClick = onDismiss),
                ) {
                    Icon(
                        imageVector = NavBeamIcons.X,
                        contentDescription = "Close quick ride settings",
                        tint = colors.textMid,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (showNavModeControl) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    ) {
                        NavBeamEyebrow("Navigation mode")
                        Icon(
                            imageVector = if (navMode == "Map") NavBeamIcons.Route else NavBeamIcons.Navi,
                            contentDescription = null,
                            tint = if (navMode == "Map") colors.primary else colors.textLo,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    NavBeamSegmentedControl(
                        options = listOf("Map", "Arrow"),
                        selected = navMode,
                        onSelect = onNavModeChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onRouteLineAnimatedChange(!routeLineAnimated) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Animated route arrows",
                            color = colors.textHi,
                            fontSize = 14.sp,
                            fontFamily = GeistFamily,
                        )
                        Text(
                            text = "Show moving direction arrows along the route",
                            color = colors.textLo,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    NavBeamToggle(on = routeLineAnimated, onChange = onRouteLineAnimatedChange)
                }
            }

            if (navMode == "Map") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavBeamEyebrow("Map Rotation")
                    NavBeamSegmentedControl(
                        options = listOf("North-Up", "Heading-Up"),
                        selected = if (headingUp) "Heading-Up" else "North-Up",
                        onSelect = { selected ->
                            val wantsHeadingUp = selected == "Heading-Up"
                            if (wantsHeadingUp != headingUp) {
                                onToggleHeadingUp()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavBeamEyebrow("Stream Quality")
                    NavBeamSegmentedControl(
                        options = listOf("Max", "Smooth", "Balanced", "RE Stock", "Battery Saver", "Custom"),
                        selected = streamQuality,
                        onSelect = onStreamQualityChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavBeamEyebrow("Route Line Color")

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        RouteColorPresets.forEach { (name, hex) ->
                            val isSelected = routeColorName == name
                            val badgeColor = remember(name, hex, customRouteColorHex) {
                                try {
                                    val finalHex = if (name == "Custom") customRouteColorHex else hex
                                    val cleanHex = finalHex.trim().removePrefix("#")
                                    val longVal = cleanHex.toLong(16)
                                    val fullHex = if (cleanHex.length <= 6) 0xFF000000 or longVal else longVal
                                    Color(fullHex)
                                } catch (_: Exception) {
                                    Color.Gray
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        if (name == "Custom") {
                                            showColorPickerDialog = true
                                        } else {
                                            onRouteColorSelect(name)
                                        }
                                    },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(badgeColor)
                                        .border(
                                            width = if (isSelected) 2.5.dp else 1.dp,
                                            color = if (isSelected) colors.textHi else colors.line3,
                                            shape = CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (name == "Custom") {
                                        Icon(
                                            imageVector = NavBeamIcons.Edit,
                                            contentDescription = null,
                                            tint = colors.textHi,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = name.split(" ").last(),
                                    color = if (isSelected) colors.textHi else colors.textLo,
                                    fontSize = 11.sp,
                                    fontFamily = GeistFamily,
                                    modifier = Modifier.padding(top = 4.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavBeamEyebrow("Route Line Thickness")
                        Text(
                            text = "${routeLineWidth.roundToInt()} dp",
                            color = colors.textHi,
                            fontSize = 13.sp,
                            fontFamily = GeistMonoFamily,
                        )
                    }
                    Slider(
                        value = routeLineWidth,
                        onValueChange = onRouteLineWidthChange,
                        valueRange = 4f..20f,
                        steps = 15,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.primary,
                            activeTrackColor = colors.primary,
                            inactiveTrackColor = colors.line3,
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onRouteLineAnimatedChange(!routeLineAnimated) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Animated route arrows",
                            color = colors.textHi,
                            fontSize = 14.sp,
                            fontFamily = GeistFamily,
                        )
                        Text(
                            text = "Show moving direction arrows along the route",
                            color = colors.textLo,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    NavBeamToggle(on = routeLineAnimated, onChange = onRouteLineAnimatedChange)
                }
            }

            if (showRouteAvoidControls) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavBeamEyebrow("Route Preferences")
                    NavBeamSegmentedControl(
                        options = RouteTravelMode.entries.map { it.label },
                        selected = routeOptions.travelMode.label,
                        onSelect = { label -> onTravelModeChange(RouteTravelMode.fromLabel(label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AvoidOptionChip(
                            label = "Avoid Tolls",
                            selected = routeOptions.avoidTolls,
                            onClick = { onAvoidTollsChange(!routeOptions.avoidTolls) },
                            modifier = Modifier.weight(1f),
                        )
                        AvoidOptionChip(
                            label = "No Highways",
                            selected = routeOptions.avoidHighways,
                            onClick = { onAvoidHighwaysChange(!routeOptions.avoidHighways) },
                            modifier = Modifier.weight(1f),
                        )
                        AvoidOptionChip(
                            label = "No Ferries",
                            selected = routeOptions.avoidFerries,
                            onClick = { onAvoidFerriesChange(!routeOptions.avoidFerries) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onKeepAwakeChange(!keepAwake) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Keep dash awake",
                        color = colors.textHi,
                        fontSize = 14.sp,
                        fontFamily = GeistFamily,
                    )
                    Text(
                        text = "Prevent dash display sleep while connected",
                        color = colors.textLo,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                NavBeamToggle(on = keepAwake, onChange = onKeepAwakeChange)
            }
        }
    }

    if (showColorPickerDialog) {
        ColorPickerDialog(
            initialColorHex = customRouteColorHex,
            onSave = { newColor ->
                onCustomRouteColorSave(newColor)
                showColorPickerDialog = false
            },
            onDismiss = { showColorPickerDialog = false },
        )
    }
}

@Composable
private fun AvoidOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NavBeamTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(36.dp)
            .clip(shape)
            .background(if (selected) colors.primaryTint else colors.bg1)
            .border(1.dp, if (selected) colors.primary else colors.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.primary else colors.textLo,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GeistFamily,
            maxLines = 1,
        )
    }
}
