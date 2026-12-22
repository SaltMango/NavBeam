package io.github.saltmango.navbeam.system.osm

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.OsmMapTheme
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

    @Test
    fun buildAppliesRecoloredBaseThemesAndPreservesDedicatedRoadsOnlyTemplates() {
        val fullTemplate = """
            {
              "version": 8,
              "sources": {},
              "layers": [
                {"id": "land", "type": "background", "paint": {"background-color": "#000000"}},
                {"id": "water", "type": "fill", "source": "zone", "paint": {"fill-color": "#000000"}},
                {"id": "local-casing", "type": "line", "source": "zone", "paint": {"line-color": "#000000"}},
                {"id": "local", "type": "line", "source": "zone", "paint": {"line-color": "#000000"}},
                {"id": "main-casing", "type": "line", "source": "zone", "paint": {"line-color": "#000000"}},
                {"id": "main", "type": "line", "source": "zone", "paint": {"line-color": "#000000"}},
                {"id": "town", "type": "symbol", "source": "zone", "paint": {"text-color": "#000000", "text-halo-color": "#000000"}},
                {"id": "street", "type": "symbol", "source": "zone", "paint": {"text-color": "#000000", "text-halo-color": "#000000"}}
              ]
            }
        """.trimIndent()
        val seenTemplates = mutableListOf<DashMapStyle>()
        val styles = OsmStyles { style ->
            seenTemplates += style
            fullTemplate
        }
        val zone = File("/tmp/theme-zone.pmtiles")
        val recoloredThemes = OsmMapTheme.entries.filter { it.recolorBaseLayers }
        assertEquals(5, recoloredThemes.size)
        assertEquals(2, OsmMapTheme.entries.count { !it.recolorBaseLayers })

        recoloredThemes.forEach { theme ->
            val root = JSONObject(styles.build(MapContent(DashMapStyle.Day, listOf(zone), emptyList(), null, null, theme = theme)))
            assertEquals("NavBeam ${theme.displayName}", root.getString("name"))
            val byId = buildMap {
                val layers = root.getJSONArray("layers")
                for (i in 0 until layers.length()) {
                    val obj = layers.getJSONObject(i)
                    put(obj.getString("id"), obj.getJSONObject("paint"))
                }
            }
            assertEquals(theme.landColorHex, byId.getValue("land").getString("background-color"))
            assertEquals(theme.waterColorHex, byId.getValue("water-0").getString("fill-color"))
            assertEquals(theme.localCasingColorHex, byId.getValue("local-casing-0").getString("line-color"))
            assertEquals(theme.localRoadColorHex, byId.getValue("local-0").getString("line-color"))
            assertEquals(theme.mainCasingColorHex, byId.getValue("main-casing-0").getString("line-color"))
            assertEquals(theme.mainRoadColorHex, byId.getValue("main-0").getString("line-color"))
            assertEquals(theme.textColorHex, byId.getValue("town-0").getString("text-color"))
            assertEquals(theme.textHaloColorHex, byId.getValue("town-0").getString("text-halo-color"))
            assertEquals(theme.textColorHex, byId.getValue("street-0").getString("text-color"))
        }

        assertEquals(
            listOf(DashMapStyle.Day, DashMapStyle.Day, DashMapStyle.Day, DashMapStyle.Night, DashMapStyle.Night),
            seenTemplates,
        )

        val seenAssets = mutableListOf<String>()
        val roadsStyles = OsmStyles.withThemeTemplates { theme ->
            seenAssets += theme.assetPath
            File("src/main/assets/${theme.assetPath}").let { f ->
                if (f.exists()) f.readText() else File("app/src/main/assets/${theme.assetPath}").readText()
            }
        }
        listOf(OsmMapTheme.DASH_DAY, OsmMapTheme.DASH_NIGHT).forEach { theme ->
            val root = JSONObject(roadsStyles.build(MapContent(DashMapStyle.Day, listOf(zone), emptyList(), 0x112233, 8f, theme = theme)))
            val layerIds = buildList {
                val layers = root.getJSONArray("layers")
                for (i in 0 until layers.length()) add(layers.getJSONObject(i).getString("id"))
            }
            assertTrue(layerIds.contains("background"))
            assertTrue(layerIds.contains("road-motorway-0"))
            assertTrue(layerIds.indexOf("route-line") < layerIds.indexOf("road-labels-0"))
            assertEquals("asset://glyphs/{fontstack}/{range}.pbf", root.getString("glyphs"))
        }
        assertEquals(listOf("osm/dash_roads_day.json", "osm/dash_roads_night.json"), seenAssets)
    }

    @Test
    fun allSevenThemesBuildCleanlyInBothDayAndNightAppModes() {
        val styles = OsmStyles.withThemeTemplates { theme ->
            File("src/main/assets/${theme.assetPath}").let { f ->
                if (f.exists()) f.readText() else File("app/src/main/assets/${theme.assetPath}").readText()
            }
        }
        val zone = File("/tmp/audit-zone.pmtiles")
        val route = listOf(GeoPoint(12.97, 77.59), GeoPoint(12.98, 77.60))

        assertEquals(7, OsmMapTheme.entries.size)
        assertEquals(OsmMapTheme.VOYAGER, OsmMapTheme.resolve(null, DashMapStyle.Day))
        assertEquals(OsmMapTheme.DARK_MATTER, OsmMapTheme.resolve(null, DashMapStyle.Night))

        for (theme in OsmMapTheme.entries) {
            for (appStyle in DashMapStyle.entries) {
                assertEquals(theme, OsmMapTheme.resolve(theme, appStyle))
                val built = JSONObject(
                    styles.build(
                        MapContent(
                            style = appStyle,
                            archives = listOf(zone),
                            route = route,
                            color = 0xFF00FF,
                            width = 8f,
                            includeAlternatives = true,
                            theme = theme,
                        ),
                    ),
                )
                assertEquals(8, built.getInt("version"))
                assertEquals("asset://glyphs/{fontstack}/{range}.pbf", built.getString("glyphs"))
                val sources = built.getJSONObject("sources")
                assertEquals("pmtiles://file:///tmp/audit-zone.pmtiles", sources.getJSONObject("zone0").getString("url"))
                assertTrue(sources.has("route"))
                assertTrue(sources.has("route-alt"))

                val layers = built.getJSONArray("layers")
                val layerIds = (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
                assertTrue("Missing route-line for $theme / $appStyle", "route-line" in layerIds)
                assertTrue("Missing route-alt-line for $theme / $appStyle", "route-alt-line" in layerIds)

                val bgLayer = layers.getJSONObject(0)
                val bgPaint = bgLayer.getJSONObject("paint")
                assertEquals(theme.landColorHex, bgPaint.getString("background-color"))
            }
        }
    }
}
