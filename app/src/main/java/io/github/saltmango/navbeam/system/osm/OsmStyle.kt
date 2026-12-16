package io.github.saltmango.navbeam.system.osm

import android.content.Context
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.RouteWidthScale
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

internal data class MapContent(
    val style: DashMapStyle,
    val archives: List<File>,
    val route: List<GeoPoint>,
    val color: Int?,
    val width: Float?,
    val includeAlternatives: Boolean = false,
)

/** Interleaves zones by cartographic layer so roads and labels survive zone boundaries. */
internal class OsmStyles(private val template: (DashMapStyle) -> String) {
    constructor(context: Context) : this(cachedAssetReader(context.applicationContext))

    companion object {
        private fun cachedAssetReader(appContext: Context): (DashMapStyle) -> String {
            val cache = ConcurrentHashMap<DashMapStyle, String>()
            return { style ->
                cache.getOrPut(style) {
                    val name = if (style == DashMapStyle.Day) "day" else "night"
                    appContext.assets.open("osm/dash_$name.json").bufferedReader().use { it.readText() }
                }
            }
        }
    }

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
                    val copy = JSONObject()
                    val keys = layer.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        copy.put(k, layer.get(k))
                    }
                    layers.put(copy.put("id", "${layer.getString("id")}-$i").put("source", "zone$i"))
                }
            }
        }
        if (!routeAdded) addRoute(content, sources, layers)
        return root.put("sources", sources).put("layers", layers).toString()
    }

    fun routeGeoJson(route: List<GeoPoint>): String = routeDataObject(route).toString()

    fun alternativeRoutesGeoJson(
        routeOptions: List<List<GeoPoint>>,
        selectedIndex: Int,
    ): String {
        val features = JSONArray()
        routeOptions.forEachIndexed { idx, pts ->
            if (idx != selectedIndex && pts.size >= 2) {
                val coords = JSONArray()
                pts.forEach { coords.put(JSONArray().put(it.lng).put(it.lat)) }
                val feature = JSONObject()
                    .put("type", "Feature")
                    .put("properties", JSONObject().put("routeIndex", idx))
                    .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coords))
                features.put(feature)
            }
        }
        return JSONObject()
            .put("type", "FeatureCollection")
            .put("features", features)
            .toString()
    }

    fun routeLineColor(color: Int?): String =
        String.format(Locale.ROOT, "#%06x", (color ?: 0x7755ff) and 0xffffff)

    fun routeLineWidth(width: Float?): Float = RouteWidthScale.clampBaseWidth(width)

    fun routeLineWidthExpressionJson(width: Float?): String =
        widthExpression(RouteWidthScale.widthStops(width)).toString()

    fun routeCasingWidthExpressionJson(width: Float?): String =
        widthExpression(RouteWidthScale.casingWidthStops(width)).toString()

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

    private fun widthExpression(stops: List<Pair<Float, Float>>): JSONArray {
        val expr = JSONArray()
            .put("interpolate")
            .put(JSONArray().put("linear"))
            .put(JSONArray().put("zoom"))
        for ((zoom, width) in stops) {
            expr.put(zoom.toDouble())
            expr.put((width * 100f).roundToInt() / 100.0)
        }
        return expr
    }

    private fun addRoute(content: MapContent, sources: JSONObject, layers: JSONArray) {
        if (content.includeAlternatives) {
            sources.put(
                "route-alt",
                JSONObject().put("type", "geojson").put(
                    "data",
                    JSONObject().put("type", "FeatureCollection").put("features", JSONArray()),
                ),
            )
            val altCasingExpr = widthExpression(RouteWidthScale.casingWidthStops(content.width))
            val altLineExpr = widthExpression(RouteWidthScale.widthStops(content.width))
            layers.put(
                JSONObject().put("id", "route-alt-casing").put("type", "line").put("source", "route-alt")
                    .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                    .put("paint", JSONObject().put("line-color", "#252433").put("line-opacity", 0.35).put("line-width", altCasingExpr)),
            )
            layers.put(
                JSONObject().put("id", "route-alt-line").put("type", "line").put("source", "route-alt")
                    .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                    .put("paint", JSONObject().put("line-color", "#7b849b").put("line-opacity", 0.72).put("line-width", altLineExpr)),
            )
        }

        sources.put("route", JSONObject().put("type", "geojson").put("data", routeDataObject(content.route)))
        val color = routeLineColor(content.color)
        val casingExpr = widthExpression(RouteWidthScale.casingWidthStops(content.width))
        val lineExpr = widthExpression(RouteWidthScale.widthStops(content.width))
        for ((id, paint) in listOf("route-casing" to ("#252433" to casingExpr), "route-line" to (color to lineExpr))) {
            layers.put(JSONObject().put("id", id).put("type", "line").put("source", "route")
                .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                .put("paint", JSONObject().put("line-color", paint.first).put("line-width", paint.second)))
        }
    }
}
