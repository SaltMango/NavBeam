package io.github.saltmango.navbeam.ui.components

import io.github.saltmango.navbeam.system.osm.shiftedCenterForViewport
import io.github.saltmango.navbeam.dash.render.Mercator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmViewportMathTest {

    @Test
    fun shiftedCenterForViewport_noOverlap_returnsOriginalCenter() {
        val lat = 11.88897
        val lng = 75.36100
        val shifted = shiftedCenterForViewport(
            lat = lat,
            lng = lng,
            zoom = 15,
            viewHeightPx = 2144,
            tileSizePx = 512,
            topOverlapPx = 0,
            bottomOverlapPx = 0,
        )
        assertEquals(lat, shifted.latitude, 1e-6)
        assertEquals(lng, shifted.longitude, 1e-6)
    }

    @Test
    fun shiftedCenterForViewport_largeBottomSheet_shiftsMapCenterSouthSoTargetMovesUp() {
        val lat = 11.88897
        val lng = 75.36100
        val zoom = 15.toByte()
        val viewHeight = 2144
        val tileSize = 512
        val topOverlap = 417
        val bottomOverlap = 973

        val shifted = shiftedCenterForViewport(
            lat = lat,
            lng = lng,
            zoom = zoom,
            viewHeightPx = viewHeight,
            tileSizePx = tileSize,
            topOverlapPx = topOverlap,
            bottomOverlapPx = bottomOverlap,
        )

        // Because the bottom sheet covers more height than the top search overlay,
        // the map center must move south (smaller latitude) so the route appears higher.
        assertTrue(shifted.latitude < lat)
        assertEquals(lng, shifted.longitude, 1e-6)

        // Verify the target latitude lands at the exact vertical midpoint of the open window.
        val visibleCenterY = topOverlap + (viewHeight - topOverlap - bottomOverlap) / 2.0
        val tileDeltaY = Mercator.latToTileY(shifted.latitude, zoom.toInt()) -
            Mercator.latToTileY(lat, zoom.toInt())
        val renderedY = viewHeight / 2.0 - tileDeltaY * tileSize
        assertEquals(visibleCenterY, renderedY, 1e-3)
    }
}
