package io.github.saltmango.navbeam.dash.nav

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.LogRedactor
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.MapsKeyManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class RouteError {
    MISSING_API_KEY,
    REQUEST_DENIED,
    OVER_QUERY_LIMIT,
    ZERO_RESULTS,
    INVALID_REQUEST,
    HTTP_ERROR,
    NETWORK_ERROR,
    PARSE_ERROR,
    PROVIDER_UNAVAILABLE,
}

sealed class RouteOutcome {
    data class Success(val route: Route) : RouteOutcome()
    data class Failure(val error: RouteError, val message: String) : RouteOutcome()
}

/**
 * Fetches road routes using the user-selected [MapProviderMode]:
 * - [MapProviderMode.DIRECTIONS] -> Google Directions API (`maps.googleapis.com/maps/api/directions/json`)
 * - [MapProviderMode.ROUTES]     -> Google Routes API (`routes.googleapis.com/directions/v2:computeRoutes`)
 * - [MapProviderMode.OSM]        -> Reserved for future keyless OpenStreetMap routing
 *
 * Each Google mode uses its own separately configured API key from [MapsKeyManager].
 */
object Router {
    private const val TAG = "Router"
    internal const val MAX_ROUTE_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val MAX_ERROR_RESPONSE_BYTES = 64 * 1024

    suspend fun route(context: Context, from: GeoPoint, to: GeoPoint): Route? =
        route(context, from, listOf(to))

    suspend fun route(context: Context, from: GeoPoint, stops: List<GeoPoint>): Route? =
        (routeWithOutcome(context, from, stops) as? RouteOutcome.Success)?.route

    suspend fun routeWithOutcome(
        context: Context,
        from: GeoPoint,
        stops: List<GeoPoint>,
        mode: MapProviderMode = MapsKeyManager.activeMode(context),
        dispatcher: CoroutineDispatcher = AppDispatchers.networking,
    ): RouteOutcome = withContext(dispatcher) {
        if (stops.isEmpty()) {
            return@withContext RouteOutcome.Failure(RouteError.INVALID_REQUEST, "No destination provided.")
        }
        if (!isValidPoint(from) || stops.any { !isValidPoint(it) }) {
            return@withContext RouteOutcome.Failure(RouteError.INVALID_REQUEST, "Invalid route coordinates.")
        }

        when (mode) {
            MapProviderMode.DIRECTIONS -> {
                val apiKey = MapsKeyManager.getKey(context, MapProviderMode.DIRECTIONS)
                if (apiKey.isBlank()) {
                    AppLog.w(TAG, "Directions API key is missing")
                    return@withContext RouteOutcome.Failure(
                        RouteError.MISSING_API_KEY,
                        "Directions API key is missing. Add it in Menu settings.",
                    )
                }
                fetchDirections(apiKey, from, stops)
            }

            MapProviderMode.ROUTES -> {
                val apiKey = MapsKeyManager.getKey(context, MapProviderMode.ROUTES)
                if (apiKey.isBlank()) {
                    AppLog.w(TAG, "Routes API key is missing")
                    return@withContext RouteOutcome.Failure(
                        RouteError.MISSING_API_KEY,
                        "Routes API key is missing. Add it in Menu settings.",
                    )
                }
                fetchRoutes(apiKey, from, stops)
            }

            MapProviderMode.OSM -> {
                RouteOutcome.Failure(
                    RouteError.PROVIDER_UNAVAILABLE,
                    "OpenStreetMap routing is coming soon. Switch to Directions or Routes in Menu.",
                )
            }
        }
    }

    // ── Backend A: Google Directions API ──────────────────────────────────────

    private const val DIRECTIONS_BASE = "https://maps.googleapis.com/maps/api/directions/json"

    internal fun buildDirectionsUrl(
        apiKey: String,
        from: GeoPoint,
        stops: List<GeoPoint>,
        travelMode: String = "two_wheeler",
    ): String {
        val originStr = urlEncode("${from.lat},${from.lng}")
        val destStr = urlEncode("${stops.last().lat},${stops.last().lng}")
        val modeStr = urlEncode(travelMode)
        val keyStr = urlEncode(apiKey.trim())

        val sb = StringBuilder(DIRECTIONS_BASE)
            .append("?origin=").append(originStr)
            .append("&destination=").append(destStr)
            .append("&mode=").append(modeStr)
            .append("&departure_time=now")
            .append("&traffic_model=best_guess")
            .append("&units=metric")
            .append("&language=en")
            .append("&alternatives=false")

        if (stops.size > 1) {
            val waypointsStr = stops.subList(0, stops.size - 1)
                .joinToString("|") { "${it.lat},${it.lng}" }
            sb.append("&waypoints=").append(urlEncode(waypointsStr))
        }

        sb.append("&key=").append(keyStr)
        return sb.toString()
    }

    private fun fetchDirections(apiKey: String, from: GeoPoint, stops: List<GeoPoint>): RouteOutcome {
        val primary = executeDirectionsRequest(buildDirectionsUrl(apiKey, from, stops, travelMode = "two_wheeler"))
        // Google Directions `two_wheeler` is only available in select countries; fall back to `driving` on ZERO_RESULTS.
        if (primary is RouteOutcome.Failure && primary.error == RouteError.ZERO_RESULTS) {
            AppLog.i(TAG) { "Directions two_wheeler returned ZERO_RESULTS; retrying with driving" }
            return executeDirectionsRequest(buildDirectionsUrl(apiKey, from, stops, travelMode = "driving"))
        }
        return primary
    }

    private fun executeDirectionsRequest(url: String): RouteOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.use { readBoundedUtf8(it) }
                parseDirectionsOutcome(body)
            } else {
                val err = conn.errorStream?.use { readBoundedUtf8(it, maxBytes = MAX_ERROR_RESPONSE_BYTES) }.orEmpty()
                val redacted = LogRedactor.redact(err)
                AppLog.w(TAG, "Directions API HTTP $code: $redacted")
                // Some Google error responses include JSON status/error_message even on non-2xx
                val parsed = runCatching { parseDirectionsOutcome(err) }.getOrNull()
                if (parsed is RouteOutcome.Failure) {
                    parsed
                } else {
                    RouteOutcome.Failure(
                        mapHttpError(code),
                        "Directions API error (HTTP $code).",
                    )
                }
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "fetchDirections failed: ${LogRedactor.redact(e.message.orEmpty())}")
            RouteOutcome.Failure(
                RouteError.NETWORK_ERROR,
                "Directions request failed. Check your network connection.",
            )
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseDirectionsOutcome(json: String): RouteOutcome {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            AppLog.w(TAG, "parseDirections invalid JSON: ${LogRedactor.redact(e.message.orEmpty())}")
            return RouteOutcome.Failure(RouteError.PARSE_ERROR, "Invalid response from Directions API.")
        }

        val status = root.optString("status")
        val rawErrMsg = LogRedactor.redact(root.optString("error_message")).trim()
        if (status != "OK") {
            AppLog.w(TAG, "Directions API status=$status msg=$rawErrMsg")
            return when (status) {
                "ZERO_RESULTS", "NOT_FOUND" -> RouteOutcome.Failure(
                    RouteError.ZERO_RESULTS,
                    rawErrMsg.ifBlank { "No route found between these points." },
                )
                "REQUEST_DENIED" -> RouteOutcome.Failure(
                    RouteError.REQUEST_DENIED,
                    rawErrMsg.ifBlank { "Directions API request denied. Check your Directions API key and enabled APIs." },
                )
                "OVER_DAILY_LIMIT", "OVER_QUERY_LIMIT" -> RouteOutcome.Failure(
                    RouteError.OVER_QUERY_LIMIT,
                    rawErrMsg.ifBlank { "Directions API quota exceeded." },
                )
                "INVALID_REQUEST", "MAX_WAYPOINTS_EXCEEDED", "MAX_ROUTE_LENGTH_EXCEEDED" -> RouteOutcome.Failure(
                    RouteError.INVALID_REQUEST,
                    rawErrMsg.ifBlank { "Invalid route request ($status)." },
                )
                else -> RouteOutcome.Failure(
                    RouteError.PARSE_ERROR,
                    rawErrMsg.ifBlank { "Directions API failed ($status)." },
                )
            }
        }

        val routes = root.optJSONArray("routes")
        if (routes == null || routes.length() == 0) {
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "Directions API returned no routes.")
        }
        val r0 = routes.getJSONObject(0)

        val geometry = ArrayList<GeoPoint>()
        val legs = r0.optJSONArray("legs")
        if (legs != null) {
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                val steps = leg.optJSONArray("steps")
                if (steps != null) {
                    for (si in 0 until steps.length()) {
                        val step = steps.getJSONObject(si)
                        val stepPoly = step.optJSONObject("polyline")?.optString("points")
                        if (!stepPoly.isNullOrEmpty()) {
                            val pts = PolylineCodec.decode(stepPoly)
                            for (pt in pts) {
                                if (geometry.isEmpty() || geometry.last() != pt) {
                                    geometry.add(pt)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (geometry.isEmpty()) {
            val overviewPolyline = r0.optJSONObject("overview_polyline")?.optString("points")
            if (!overviewPolyline.isNullOrEmpty()) {
                geometry.addAll(PolylineCodec.decode(overviewPolyline))
            }
        }
        if (geometry.size < 2) {
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "Route geometry is empty.")
        }

        val cum = buildCumulative(geometry)

        var totalStaticSec = 0.0
        var totalTrafficSec = 0.0
        var totalDistMeters = 0.0
        val maneuvers = ArrayList<Maneuver>()

        if (legs != null) {
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                val staticSec = leg.optJSONObject("duration")?.optDouble("value", 0.0) ?: 0.0
                val trafficSec = leg.optJSONObject("duration_in_traffic")?.optDouble("value", staticSec) ?: staticSec
                val dist = leg.optJSONObject("distance")?.optDouble("value", 0.0) ?: 0.0

                totalStaticSec += staticSec
                totalTrafficSec += trafficSec
                totalDistMeters += dist

                val steps = leg.optJSONArray("steps")
                if (steps != null) {
                    for (si in 0 until steps.length()) {
                        val step = steps.getJSONObject(si)
                        val loc = step.optJSONObject("start_location") ?: continue
                        val p = GeoPoint(loc.getDouble("lat"), loc.getDouble("lng"))
                        val maneuverToken = step.optString("maneuver")
                        val instruction = stripHtml(step.optString("html_instructions"))
                        val type = ManeuverType.fromGoogle(maneuverToken, instruction)
                        maneuvers.add(
                            Maneuver(
                                type = type,
                                instruction = instruction,
                                location = p,
                                cumulativeMeters = nearestCumulative(p, geometry, cum),
                                rawGoogleManeuver = maneuverToken.takeIf { it.isNotEmpty() },
                            )
                        )
                    }
                }
            }
        }

        val finalMeters = if (totalDistMeters > 0.0) totalDistMeters else cum.last()

        AppLog.d(TAG) { "Parsed Route (Directions): totalMeters=$finalMeters. Maneuvers count=${maneuvers.size}" }
        maneuvers.forEachIndexed { index, m ->
            AppLog.d(TAG) {
                "  Maneuver[$index]: type=${m.type}, rawGoogle=${m.rawGoogleManeuver}, cumMeters=${m.cumulativeMeters}, instr=\"${m.instruction}\" -> dashCode=0x%02X".format(m.dashCode)
            }
        }

        return RouteOutcome.Success(
            Route(
                geometry = geometry,
                maneuvers = maneuvers,
                totalMeters = finalMeters,
                totalSeconds = totalTrafficSec,
                staticSeconds = totalStaticSec,
                cumulative = cum,
            )
        )
    }

    // ── Backend B: Google Routes API ──────────────────────────────────────────

    private const val ROUTES_ENDPOINT =
        "https://routes.googleapis.com/directions/v2:computeRoutes"

    /**
     * Field mask for Routes API — list only leaf fields.
     * Do NOT mix a parent (e.g. routes.legs.steps) with its children in the same mask;
     * that causes a 400 FieldMask error from the API.
     */
    internal const val ROUTES_FIELD_MASK =
        "routes.polyline.encodedPolyline," +
        "routes.legs.distanceMeters," +
        "routes.legs.duration," +
        "routes.legs.staticDuration," +
        "routes.legs.steps.startLocation," +
        "routes.legs.steps.navigationInstruction"

    private fun fetchRoutes(apiKey: String, from: GeoPoint, stops: List<GeoPoint>): RouteOutcome {
        val requestBody = buildRoutesBody(from, stops)
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(ROUTES_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-Goog-Api-Key", apiKey.trim())
                setRequestProperty("X-Goog-FieldMask", ROUTES_FIELD_MASK)
            }
            conn.outputStream.use { it.write(requestBody.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.use { readBoundedUtf8(it) }
                parseRoutesOutcome(body)
            } else {
                val err = conn.errorStream?.use { readBoundedUtf8(it, maxBytes = MAX_ERROR_RESPONSE_BYTES) }.orEmpty()
                val redacted = LogRedactor.redact(err)
                AppLog.w(TAG, "Routes API HTTP $code: $redacted")
                val parsed = runCatching { parseRoutesOutcome(err) }.getOrNull()
                if (parsed is RouteOutcome.Failure && parsed.error != RouteError.ZERO_RESULTS) {
                    parsed
                } else {
                    RouteOutcome.Failure(
                        mapHttpError(code),
                        "Routes API error (HTTP $code).",
                    )
                }
            }
        } catch (e: Exception) {
            AppLog.w(TAG, "fetchRoutes failed: ${LogRedactor.redact(e.message.orEmpty())}")
            RouteOutcome.Failure(
                RouteError.NETWORK_ERROR,
                "Routes request failed. Check your network connection.",
            )
        } finally {
            conn?.disconnect()
        }
    }

    internal fun buildRoutesBody(from: GeoPoint, stops: List<GeoPoint>): String =
        JSONObject().apply {
            put("origin", JSONObject().apply {
                put("location", JSONObject().apply {
                    put("latLng", JSONObject().apply {
                        put("latitude", from.lat)
                        put("longitude", from.lng)
                    })
                })
            })
            put("destination", JSONObject().apply {
                put("location", JSONObject().apply {
                    put("latLng", JSONObject().apply {
                        put("latitude", stops.last().lat)
                        put("longitude", stops.last().lng)
                    })
                })
            })
            if (stops.size > 1) {
                val intermediates = JSONArray()
                for (i in 0 until stops.size - 1) {
                    val stop = stops[i]
                    intermediates.put(JSONObject().apply {
                        put("location", JSONObject().apply {
                            put("latLng", JSONObject().apply {
                                put("latitude", stop.lat)
                                put("longitude", stop.lng)
                            })
                        })
                    })
                }
                put("intermediates", intermediates)
            }
            put("travelMode", "TWO_WHEELER")
            put("routingPreference", "TRAFFIC_AWARE")
            put("polylineQuality", "HIGH_QUALITY")
            put("computeAlternativeRoutes", false)
            put("languageCode", "en-US")
        }.toString()

    internal fun parseRoutesOutcome(json: String): RouteOutcome {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            AppLog.w(TAG, "parseRoutes invalid JSON: ${LogRedactor.redact(e.message.orEmpty())}")
            return RouteOutcome.Failure(RouteError.PARSE_ERROR, "Invalid response from Routes API.")
        }

        if (root.has("error")) {
            val err = root.getJSONObject("error")
            val code = err.optInt("code", 0)
            val status = err.optString("status")
            val msg = LogRedactor.redact(err.optString("message")).trim()
            AppLog.w(TAG, "Routes API error: code=$code status=$status message=$msg")
            val mapped = when {
                code == 401 || code == 403 || status == "PERMISSION_DENIED" -> RouteError.REQUEST_DENIED
                code == 429 || status == "RESOURCE_EXHAUSTED" -> RouteError.OVER_QUERY_LIMIT
                code == 400 || status == "INVALID_ARGUMENT" -> RouteError.INVALID_REQUEST
                else -> RouteError.HTTP_ERROR
            }
            return RouteOutcome.Failure(
                mapped,
                msg.ifBlank { "Routes API failed ($status)." },
            )
        }

        val routes = root.optJSONArray("routes")
        if (routes == null || routes.length() == 0) {
            AppLog.w(TAG, "Routes API returned 0 routes")
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "No route found between these points.")
        }
        val r0 = routes.getJSONObject(0)

        val polyline = r0.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty()
        if (polyline.isEmpty()) {
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "Route geometry is empty.")
        }
        val geometry = PolylineCodec.decode(polyline)
        if (geometry.size < 2) {
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "Route geometry is empty.")
        }

        val cum = buildCumulative(geometry)

        val legs = r0.optJSONArray("legs")
        var totalStaticSec = 0.0
        var totalTrafficSec = 0.0
        var totalDistMeters = 0.0
        val maneuvers = ArrayList<Maneuver>()

        if (legs != null) {
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                val trafficSec = parseDurationSeconds(leg.optJSONObject("duration"))
                val staticSec = parseDurationSeconds(leg.optJSONObject("staticDuration")).takeIf { it > 0.0 } ?: trafficSec
                val dist = leg.optDouble("distanceMeters", 0.0)

                totalStaticSec += staticSec
                totalTrafficSec += trafficSec
                totalDistMeters += dist

                val steps = leg.optJSONArray("steps")
                if (steps != null) {
                    for (si in 0 until steps.length()) {
                        val step = steps.getJSONObject(si)
                        val latLng = step.optJSONObject("startLocation")?.optJSONObject("latLng") ?: continue
                        val p = GeoPoint(latLng.getDouble("latitude"), latLng.getDouble("longitude"))

                        val navInstr = step.optJSONObject("navigationInstruction")
                        val maneuverToken = navInstr?.optString("maneuver") ?: ""
                        val instruction = navInstr?.optString("instructions") ?: ""

                        maneuvers.add(
                            Maneuver(
                                type = ManeuverType.fromGoogle(maneuverToken, instruction),
                                instruction = instruction,
                                location = p,
                                cumulativeMeters = nearestCumulative(p, geometry, cum),
                                rawGoogleManeuver = maneuverToken.takeIf { it.isNotEmpty() },
                            )
                        )
                    }
                }
            }
        }

        val finalMeters = if (totalDistMeters > 0.0) totalDistMeters else cum.last()

        AppLog.d(TAG) { "Parsed Route (Routes API): totalMeters=$finalMeters. Maneuvers count=${maneuvers.size}" }
        maneuvers.forEachIndexed { index, m ->
            AppLog.d(TAG) {
                "  Maneuver[$index]: type=${m.type}, rawGoogle=${m.rawGoogleManeuver}, cumMeters=${m.cumulativeMeters}, instr=\"${m.instruction}\" -> dashCode=0x%02X".format(m.dashCode)
            }
        }

        return RouteOutcome.Success(
            Route(
                geometry = geometry,
                maneuvers = maneuvers,
                totalMeters = finalMeters,
                totalSeconds = totalTrafficSec,
                staticSeconds = totalStaticSec,
                cumulative = cum,
            )
        )
    }

    // ── Shared utilities ──────────────────────────────────────────────────────

    private fun isValidPoint(p: GeoPoint): Boolean =
        p.lat.isFinite() && p.lng.isFinite() && p.lat in -90.0..90.0 && p.lng in -180.0..180.0

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun mapHttpError(code: Int): RouteError = when (code) {
        401, 403 -> RouteError.REQUEST_DENIED
        429 -> RouteError.OVER_QUERY_LIMIT
        400 -> RouteError.INVALID_REQUEST
        else -> RouteError.HTTP_ERROR
    }

    /** Builds cumulative distance array parallel to [geometry]. */
    private fun buildCumulative(geometry: List<GeoPoint>): DoubleArray {
        val cum = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) {
            cum[i] = cum[i - 1] + GeoPoint.distMeters(geometry[i - 1], geometry[i])
        }
        return cum
    }

    /** Cumulative distance of the geometry vertex nearest to a maneuver location. */
    private fun nearestCumulative(p: GeoPoint, geom: List<GeoPoint>, cum: DoubleArray): Double {
        var best = 0.0
        var bestD = Double.MAX_VALUE
        for (i in geom.indices) {
            val d = GeoPoint.distMeters(p, geom[i])
            if (d < bestD) { bestD = d; best = cum[i] }
        }
        return best
    }

    /**
     * Parses a Routes API duration object of the form { "seconds": "1800" }.
     * The value is a JSON *string*, not a number — hence the manual parse.
     */
    private fun parseDurationSeconds(obj: JSONObject?): Double {
        obj ?: return 0.0
        return try {
            obj.optString("seconds", "0").toDouble()
        } catch (e: NumberFormatException) {
            AppLog.w(TAG, "parseDurationSeconds: ${e.message}")
            0.0
        }
    }

    internal fun stripHtml(html: String): String =
        html.replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()

    internal fun readBoundedUtf8(stream: InputStream, maxBytes: Int = MAX_ROUTE_RESPONSE_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw SecurityException("Route response exceeded ${maxBytes / 1024} KB limit")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}
