package io.github.saltmango.navbeam.system.osm

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OsmStyleTest {
    private val templateWithSymbol = """
        {
          "version": 8,
          "sources": {},
          "layers": [
            {"id": "land", "type": "background"},
            {"id": "water", "type": "fill", "source": "zone"},
            {"id": "town", "type": "symbol", "source": "zone"}
          ]
        }
    """.trimIndent()

    @Test
    fun buildInterleavesArchivesAndPlacesRouteBelowSymbolsEvenWhenEmpty() {
        val styles = OsmStyles { templateWithSymbol }
        val z0 = File("/tmp/southern-zone-1.pmtiles")
        val z1 = File("/tmp/western-zone-2.pmtiles")
        val json = styles.build(MapContent(DashMapStyle.Day, listOf(z0, z1), emptyList(), 0x112233, 60f))
        val root = JSONObject(json)

        val sources = root.getJSONObject("sources")
        assertEquals("pmtiles://file:///tmp/southern-zone-1.pmtiles", sources.getJSONObject("zone0").getString("url"))
        assertEquals("pmtiles://file:///tmp/western-zone-2.pmtiles", sources.getJSONObject("zone1").getString("url"))
        val routeData = sources.getJSONObject("route").getJSONObject("data")
        assertEquals("FeatureCollection", routeData.getString("type"))
        assertEquals(0, routeData.getJSONArray("features").length())

        val layerIds = buildList {
            val layers = root.getJSONArray("layers")
            for (i in 0 until layers.length()) add(layers.getJSONObject(i).getString("id"))
        }
        assertEquals(
            listOf("land", "water-0", "water-1", "route-casing", "route-line", "town-0", "town-1"),
            layerIds,
        )

        val routeLine = root.getJSONArray("layers").getJSONObject(4).getJSONObject("paint")
        assertEquals("#112233", routeLine.getString("line-color"))
        assertEquals(40.0, routeLine.getDouble("line-width"), 0.001)
    }

    @Test
    fun buildAppendsRouteWhenTemplateHasNoSymbolLayerAndFormatsLineString() {
        val noSymbolTemplate = """
            {
              "version": 8,
              "sources": {},
              "layers": [{"id": "land", "type": "background"}]
            }
        """.trimIndent()
        val styles = OsmStyles { noSymbolTemplate }
        val route = listOf(GeoPoint(12.97, 77.59), GeoPoint(12.98, 77.60))
        val json = styles.build(MapContent(DashMapStyle.Night, emptyList(), route, null, 0f))
        val root = JSONObject(json)

        val routeData = root.getJSONObject("sources").getJSONObject("route").getJSONObject("data")
        assertEquals("LineString", routeData.getString("type"))
        assertEquals(2, routeData.getJSONArray("coordinates").length())
        assertEquals("#7755ff", styles.routeLineColor(null))
        assertEquals(1f, styles.routeLineWidth(0f), 0.001f)
        assertTrue(styles.routeGeoJson(emptyList()).contains("FeatureCollection"))
    }
}
