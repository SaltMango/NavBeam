package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.MapProviderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TileProviderTest {

    @Test
    fun buildTileKey_namespacesOsmSeparatelyFromGoogleModes() {
        val gKey = TileProvider.buildTileKey(15, 23456, 15123, MapProviderMode.DIRECTIONS)
        val rKey = TileProvider.buildTileKey(15, 23456, 15123, MapProviderMode.ROUTES)
        val osmKey = TileProvider.buildTileKey(15, 23456, 15123, MapProviderMode.OSM)

        assertEquals("15/23456/15123", gKey)
        assertEquals(gKey, rKey)
        assertEquals("osm/15/23456/15123", osmKey)
        assertNotEquals(gKey, osmKey)
    }

    @Test
    fun buildTileKey_wrapsNegativeAndOverflowTileX() {
        assertEquals("osm/2/3/1", TileProvider.buildTileKey(2, -1, 1, MapProviderMode.OSM))
        assertEquals("2/0/1", TileProvider.buildTileKey(2, 4, 1, MapProviderMode.DIRECTIONS))
    }
}
