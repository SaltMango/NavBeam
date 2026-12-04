package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.system.google_shared.GoogleTileSource
import io.github.saltmango.navbeam.system.osm.OsmTileSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TileProviderTest {

    @Test
    fun buildTileKey_namespacesOsmSeparatelyFromGoogleModes() {
        val gKey = TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 15, 23456, 15123)
        val rKey = TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 15, 23456, 15123)
        val osmKey = TileProvider.buildTileKey(OsmTileSource.KEY_PREFIX, 15, 23456, 15123)

        assertEquals("15/23456/15123", gKey)
        assertEquals(gKey, rKey)
        assertEquals("osm/15/23456/15123", osmKey)
        assertNotEquals(gKey, osmKey)
    }

    @Test
    fun buildTileKey_wrapsNegativeAndOverflowTileX() {
        assertEquals("osm/2/3/1", TileProvider.buildTileKey(OsmTileSource.KEY_PREFIX, 2, -1, 1))
        assertEquals("2/0/1", TileProvider.buildTileKey(GoogleTileSource.KEY_PREFIX, 2, 4, 1))
    }
}
