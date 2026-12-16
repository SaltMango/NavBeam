package io.github.saltmango.navbeam.system.osm

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import org.json.JSONArray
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

        val routeCasingWidth = root.getJSONArray("layers").getJSONObject(3).getJSONObject("paint").getJSONArray("line-width")
        val routeLinePaint = root.getJSONArray("layers").getJSONObject(4).getJSONObject("paint")
        assertEquals("#112233", routeLinePaint.getString("line-color"))
        val lineExpr = routeLinePaint.getJSONArray("line-width")
        assertEquals("interpolate", lineExpr.getString(0))
        assertEquals("linear", lineExpr.getJSONArray(1).getString(0))
        assertEquals("zoom", lineExpr.getJSONArray(2).getString(0))
        // Clamped max base width 40f at reference zoom 15; overview < nav < detail; casing > line at all stops
        assertEquals(6.0, lineExpr.getDouble(3), 0.001)
        assertEquals(11.0, lineExpr.getDouble(5), 0.001)
        assertEquals(15.0, lineExpr.getDouble(7), 0.001)
        assertEquals(40.0, lineExpr.getDouble(8), 0.001)
        assertEquals(19.0, lineExpr.getDouble(9), 0.001)
        for (valueIndex in listOf(4, 6, 8, 10)) {
            assertTrue(routeCasingWidth.getDouble(valueIndex) > lineExpr.getDouble(valueIndex))
        }
        assertEquals(lineExpr.toString(), styles.routeLineWidthExpressionJson(60f))
        assertEquals(routeCasingWidth.toString(), styles.routeCasingWidthExpressionJson(60f))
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
        val parsedExpr = JSONArray(styles.routeLineWidthExpressionJson(8f))
        assertEquals(2.0, parsedExpr.getDouble(4), 0.001)
        assertEquals(4.4, parsedExpr.getDouble(6), 0.001)
        assertEquals(8.0, parsedExpr.getDouble(8), 0.001)
        assertEquals(14.8, parsedExpr.getDouble(10), 0.001)
        assertTrue(styles.routeGeoJson(emptyList()).contains("FeatureCollection"))
    }

    @Test
    fun buildWithAlternativesAddsAltLayersBelowPrimaryAndTagsRouteIndex() {
        val styles = OsmStyles { templateWithSymbol }
        val r0 = listOf(GeoPoint(12.97, 77.59), GeoPoint(12.98, 77.60))
        val r1 = listOf(GeoPoint(12.97, 77.59), GeoPoint(12.99, 77.61))
        val r2 = listOf(GeoPoint(12.97, 77.59), GeoPoint(13.00, 77.62))
        val json = styles.build(
            MapContent(DashMapStyle.Day, emptyList(), r0, 0x112233, 10f, includeAlternatives = true)
        )
        val root = JSONObject(json)
        val layerIds = buildList {
            val layers = root.getJSONArray("layers")
            for (i in 0 until layers.length()) add(layers.getJSONObject(i).getString("id"))
        }
        assertEquals(
            listOf("land", "route-alt-casing", "route-alt-line", "route-casing", "route-line"),
            layerIds,
        )

        val altGeoJson = JSONObject(styles.alternativeRoutesGeoJson(listOf(r0, r1, r2), selectedIndex = 1))
        val features = altGeoJson.getJSONArray("features")
        assertEquals(2, features.length())
        assertEquals(0, features.getJSONObject(0).getJSONObject("properties").getInt("routeIndex"))
        assertEquals(2, features.getJSONObject(1).getJSONObject("properties").getInt("routeIndex"))
    }
}
