package io.github.saltmango.navbeam.system.directions

import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.LogRedactor
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import io.github.saltmango.navbeam.system.google_shared.GoogleAndroidAppIdentity
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Google Directions API client and JSON/HTML step parser with `two_wheeler` -> `driving` fallback. */
object GoogleDirectionsRouter {
    private const val TAG = "GoogleDirectionsRouter"
    private const val DIRECTIONS_BASE = "https://maps.googleapis.com/maps/api/directions/json"

    fun fetch(
        apiKey: String,
        from: GeoPoint,
        stops: List<GeoPoint>,
        androidIdentity: GoogleAndroidAppIdentity? = null,
    ): RouteOutcome {
        val primary = executeRequest(buildUrl(apiKey, from, stops, travelMode = "two_wheeler"), androidIdentity)
        // `two_wheeler` is only supported in select countries; fall back to `driving` on ZERO_RESULTS.
        if (primary is RouteOutcome.Failure && primary.error == RouteError.ZERO_RESULTS) {
            AppLog.i(TAG) { "Directions two_wheeler returned ZERO_RESULTS; retrying with driving" }
            return executeRequest(buildUrl(apiKey, from, stops, travelMode = "driving"), androidIdentity)
        }
        return primary
    }

    internal fun buildUrl(
        apiKey: String,
        from: GeoPoint,
        stops: List<GeoPoint>,
        travelMode: String = "two_wheeler",
    ): String {
        val originStr = URLEncoder.encode("${from.lat},${from.lng}", Charsets.UTF_8.name())
        val destStr = URLEncoder.encode("${stops.last().lat},${stops.last().lng}", Charsets.UTF_8.name())
        val modeStr = URLEncoder.encode(travelMode, Charsets.UTF_8.name())
        val keyStr = URLEncoder.encode(apiKey.trim(), Charsets.UTF_8.name())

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
            sb.append("&waypoints=").append(URLEncoder.encode(waypointsStr, Charsets.UTF_8.name()))
        }

        sb.append("&key=").append(keyStr)
        return sb.toString()
    }

    internal fun applyAndroidHeaders(
        conn: HttpURLConnection,
        androidIdentity: GoogleAndroidAppIdentity?,
    ) {
        androidIdentity ?: return
        conn.setRequestProperty("X-Android-Package", androidIdentity.packageName)
        conn.setRequestProperty("X-Android-Cert", androidIdentity.sha1Hex)
    }

    private fun executeRequest(
        url: String,
        androidIdentity: GoogleAndroidAppIdentity? = null,
    ): RouteOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                applyAndroidHeaders(this, androidIdentity)
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.use { RouterSupport.readBoundedUtf8(it) }
                parseOutcome(body)
            } else {
                val err = conn.errorStream?.use {
                    RouterSupport.readBoundedUtf8(it, maxBytes = RouterSupport.MAX_ERROR_RESPONSE_BYTES)
                }.orEmpty()
                val redacted = LogRedactor.redact(err)
                AppLog.w(TAG, "Directions API HTTP $code: $redacted")
                val parsed = runCatching { parseOutcome(err) }.getOrNull()
                if (parsed is RouteOutcome.Failure) {
                    parsed
                } else {
                    RouteOutcome.Failure(
                        RouterSupport.mapHttpError(code),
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

    internal fun parseOutcome(json: String): RouteOutcome {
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

        val cum = RouterSupport.buildCumulative(geometry)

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
                                cumulativeMeters = RouterSupport.nearestCumulative(p, geometry, cum),
                                rawGoogleManeuver = maneuverToken.takeIf { it.isNotEmpty() },
                            )
                        )
                    }
                }
            }
        }

        val finalMeters = if (totalDistMeters > 0.0) totalDistMeters else cum.last()
        AppLog.d(TAG) { "Parsed Route (Directions): totalMeters=$finalMeters. Maneuvers count=${maneuvers.size}" }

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
}
