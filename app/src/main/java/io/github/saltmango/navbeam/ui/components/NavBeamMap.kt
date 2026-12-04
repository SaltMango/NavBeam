package io.github.saltmango.navbeam.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import io.github.saltmango.navbeam.core.map.MapPreview
import io.github.saltmango.navbeam.core.map.MapSystem

/** Recreates the provider view when the selected system or its runtime key changes. */
@Composable
fun NavBeamMap(
    system: MapSystem,
    preview: MapPreview,
    configKey: String,
    modifier: Modifier = Modifier,
) {
    key(system, configKey) {
        system.inAppMap.Render(preview, modifier)
    }
}
