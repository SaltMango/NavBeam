package io.github.saltmango.navbeam.system.osm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.modes.RenderMode

class OsmInAppMapLocationTest {

    @Test
    fun shouldEnableOsmUserLocation_requiresPreviewFlagAndAtLeastOnePermission() {
        assertTrue(shouldEnableOsmUserLocation(hasLocationPermission = true, fineGranted = true, coarseGranted = false))
        assertTrue(shouldEnableOsmUserLocation(hasLocationPermission = true, fineGranted = false, coarseGranted = true))
        assertTrue(shouldEnableOsmUserLocation(hasLocationPermission = true, fineGranted = true, coarseGranted = true))

        assertFalse(shouldEnableOsmUserLocation(hasLocationPermission = true, fineGranted = false, coarseGranted = false))
        assertFalse(shouldEnableOsmUserLocation(hasLocationPermission = false, fineGranted = true, coarseGranted = true))
    }

    @Test
    fun resolveOsmLocationRenderMode_usesCompassInRoutePreviewAndGpsInNavMode() {
        assertEquals(RenderMode.COMPASS, resolveOsmLocationRenderMode(navMode = false))
        assertEquals(RenderMode.GPS, resolveOsmLocationRenderMode(navMode = true))
    }

    @Test
    fun resolveOsmLocationPriority_matchesFineVsCoarsePermission() {
        assertEquals(LocationEngineRequest.PRIORITY_HIGH_ACCURACY, resolveOsmLocationPriority(fineGranted = true))
        assertEquals(
            LocationEngineRequest.PRIORITY_BALANCED_POWER_ACCURACY,
            resolveOsmLocationPriority(fineGranted = false),
        )
    }
}
