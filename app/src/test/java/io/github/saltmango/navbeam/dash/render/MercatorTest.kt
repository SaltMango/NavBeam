package io.github.saltmango.navbeam.dash.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MercatorTest {

    @Test
    fun tileConversions_roundTripAtZoom16() {
        val lat = 12.9716
        val lng = 77.5946
        val z = 16
        val tx = Mercator.lngToTileX(lng, z)
        val ty = Mercator.latToTileY(lat, z)

        assertEquals(lng, Mercator.tileXToLng(tx, z), 1e-6)
        assertEquals(lat, Mercator.tileYToLat(ty, z), 1e-6)
    }

    @Test
    fun haversineKm_matchesExpectedDistance() {
        val d = Mercator.haversineKm(12.9716, 77.5946, 13.0827, 80.2707)
        assertTrue("Bengaluru to Chennai ~290km, got $d", d in 280.0..305.0)
        assertEquals(0.0, Mercator.haversineKm(12.9716, 77.5946, 12.9716, 77.5946), 1e-9)
    }

    @Test
    fun offsetLatLng_shiftsCameraMatchingDashPixelConvention() {
        val lat = 12.9716
        val lng = 77.5946
        val z = 16

        assertEquals(lat to lng, Mercator.offsetLatLng(lat, lng, z, 0f, 0f))
        assertEquals(lat to lng, Mercator.offsetLatLng(lat, lng, z, Float.NaN, 10f))

        val (shiftedLat, shiftedLng) = Mercator.offsetLatLng(lat, lng, z, 64f, 32f)
        // Positive panX shifts camera east (higher lng); positive panY shifts camera south (lower lat).
        assertTrue("Expected lng > $lng, got $shiftedLng", shiftedLng > lng)
        assertTrue("Expected lat < $lat, got $shiftedLat", shiftedLat < lat)

        val dxPx = (Mercator.lngToTileX(shiftedLng, z) - Mercator.lngToTileX(lng, z)) * Mercator.TILE_SIZE
        val dyPx = (Mercator.latToTileY(shiftedLat, z) - Mercator.latToTileY(lat, z)) * Mercator.TILE_SIZE
        assertEquals(64.0, dxPx, 1e-4)
        assertEquals(32.0, dyPx, 1e-4)
    }
}
