package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.core.MapProviderMode
import org.junit.Assert.assertEquals
import org.junit.Test

class OsmOfflineRouteComponentsTest {

    @Test
    fun activeMapProviderLabel_formatsAllModesAndNullFallback() {
        assertEquals("Google Directions", activeMapProviderLabel(MapProviderMode.DIRECTIONS))
        assertEquals("Google Routes", activeMapProviderLabel(MapProviderMode.ROUTES))
        assertEquals("OSM", activeMapProviderLabel(MapProviderMode.OSM))
        assertEquals("Select", activeMapProviderLabel(null))
    }
}
