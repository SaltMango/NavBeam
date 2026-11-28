package io.github.saltmango.navbeam.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.ui.theme.NavBeamTheme

@Composable
fun MapProviderKeyDialog(
    initialMode: MapProviderMode,
    directionsApiKey: String,
    routesApiKey: String,
    onSave: (mode: MapProviderMode, key: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NavBeamTheme.colors
    var dialogMode by remember(initialMode) { mutableStateOf(initialMode) }
    var apiKeyValue by remember(initialMode, directionsApiKey, routesApiKey) {
        val key = when (initialMode) {
            MapProviderMode.DIRECTIONS -> directionsApiKey
            MapProviderMode.ROUTES -> routesApiKey
            MapProviderMode.OSM -> ""
        }
        mutableStateOf(TextFieldValue(key))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSave(dialogMode, apiKeyValue.text) }) {
                Text("Save", color = colors.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textMid)
            }
        },
        title = { Text("Map & Routing Mode", color = colors.textHi) },
        text = {
            Column {
                NavBeamSegmentedControl(
                    options = MapProviderMode.entries.map { it.shortName },
                    selected = dialogMode.shortName,
                    onSelect = { selected ->
                        val next = MapProviderMode.fromShortName(selected)
                        dialogMode = next
                        val nextKey = when (next) {
                            MapProviderMode.DIRECTIONS -> directionsApiKey
                            MapProviderMode.ROUTES -> routesApiKey
                            MapProviderMode.OSM -> ""
                        }
                        apiKeyValue = TextFieldValue(nextKey)
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
                if (dialogMode.requiresGoogleKey) {
                    val instructions = when (dialogMode) {
                        MapProviderMode.DIRECTIONS ->
                            "Paste your Google Cloud API key for Directions mode. Enable Directions API, Maps SDK for Android, and Places API."
                        MapProviderMode.ROUTES ->
                            "Paste your Google Cloud API key for Routes mode. Enable Routes API (routes.googleapis.com), Maps SDK for Android, and Places API."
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
                        label = { Text("${dialogMode.displayName} Key") },
                        placeholder = { Text("AIzaSy...") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = "OpenStreetMap (keyless MapLibre tiles & OSRM/Valhalla routing) is coming soon. Select Directions or Routes for live maps today.",
                        color = colors.textLo,
                        fontSize = 12.sp,
                    )
                }
            }
        },
        containerColor = colors.surf1,
    )
}
