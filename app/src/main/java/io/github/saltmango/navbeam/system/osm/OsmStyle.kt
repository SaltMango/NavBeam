package io.github.saltmango.navbeam.system.osm

import android.content.Context
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale

internal data class MapContent(
    val style: DashMapStyle,
    val archives: List<File>,
    val route: List<GeoPoint>,
    val color: Int?,
    val width: Float?,
)

/** Interleaves zones by cartographic layer so roads and labels survive zone boundaries. */
internal class OsmStyles(private val template: (DashMapStyle) -> String) {
    constructor(context: Context) : this({ style ->
        val name = if (style == DashMapStyle.Day) "day" else "night"
        context.assets.open("osm/dash_$name.json").bufferedReader().use { it.readText() }
    })

    fun build(content: MapContent): String {
        val root = JSONObject(template(content.style))
        val sources = JSONObject()
        val layers = JSONArray()
        for ((i, archive) in content.archives.withIndex()) {
            require(archive.isAbsolute && archive.extension == "pmtiles")
            val uri = URI("file", "", archive.absolutePath, null).toASCIIString()
            sources.put("zone$i", JSONObject().put("type", "vector").put("url", "pmtiles://$uri"))
        }
        val original = root.getJSONArray("layers")
        var routeAdded = false
        for (index in 0 until original.length()) {
            val layer = original.getJSONObject(index)
            if (!routeAdded && layer.getString("type") == "symbol") {
                addRoute(content, sources, layers)
                routeAdded = true
            }
            if (!layer.has("source")) {
                layers.put(layer)
            } else {
                content.archives.indices.forEach { i ->
                    layers.put(JSONObject(layer.toString()).put("id", "${layer.getString("id")}-$i").put("source", "zone$i"))
                }
            }
        }
        if (!routeAdded) addRoute(content, sources, layers)
        return root.put("sources", sources).put("layers", layers).toString()
    }

    fun routeGeoJson(route: List<GeoPoint>): String = routeDataObject(route).toString()

    fun routeLineColor(color: Int?): String =
        String.format(Locale.ROOT, "#%06x", (color ?: 0x7755ff) and 0xffffff)

    fun routeLineWidth(width: Float?): Float = (width ?: 8f).coerceIn(1f, 40f)

    private fun routeDataObject(route: List<GeoPoint>): JSONObject {
        if (route.size < 2) {
            return JSONObject()
                .put("type", "FeatureCollection")
                .put("features", JSONArray())
        }
        val line = JSONArray()
        route.forEach { line.put(JSONArray().put(it.lng).put(it.lat)) }
        return JSONObject().put("type", "LineString").put("coordinates", line)
    }

    private fun addRoute(content: MapContent, sources: JSONObject, layers: JSONArray) {
        sources.put("route", JSONObject().put("type", "geojson").put("data", routeDataObject(content.route)))
        val width = routeLineWidth(content.width)
        val color = routeLineColor(content.color)
        for ((id, paint) in listOf("route-casing" to ("#252433" to width + 3), "route-line" to (color to width))) {
            layers.put(JSONObject().put("id", id).put("type", "line").put("source", "route")
                .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                .put("paint", JSONObject().put("line-color", paint.first).put("line-width", paint.second.toDouble())))
        }
    }
}
