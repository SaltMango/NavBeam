package io.github.saltmango.navbeam.system.routes

import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.LogRedactor
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.PolylineCodec
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import io.github.saltmango.navbeam.system.google_shared.GoogleAndroidAppIdentity
import io.github.saltmango.navbeam.system.google_shared.GoogleHttpTransport
import io.github.saltmango.navbeam.system.google_shared.GoogleUrlConnectionFactory
import java.net.HttpURLConnection
import org.json.JSONArray
import org.json.JSONObject

/** Google Routes API v2 (`computeRoutes`) HTTP transport and traffic-aware parser. */
object GoogleRoutesRouter {
    private const val TAG = "GoogleRoutesRouter"
    private const val ROUTES_ENDPOINT = "https://routes.googleapis.com/directions/v2:computeRoutes"

    // List only leaf fields; mixing parent and child paths triggers a 400 FieldMask error.
    internal const val ROUTES_FIELD_MASK =
        "routes.description," +
            "routes.polyline.encodedPolyline," +
            "routes.legs.distanceMeters," +
            "routes.legs.duration," +
            "routes.legs.staticDuration," +
            "routes.legs.steps.startLocation," +
            "routes.legs.steps.navigationInstruction"

    fun fetch(
        apiKey: String,
        from: GeoPoint,
        stops: List<GeoPoint>,
        androidIdentity: GoogleAndroidAppIdentity? = null,
        options: RouteOptions = RouteOptions(),
        connectionFactory: GoogleUrlConnectionFactory = GoogleHttpTransport.defaultFactory,
    ): RouteOutcome {
        if (options.travelMode == RouteTravelMode.CAR) {
            return executeRequest(
                apiKey = apiKey,
                requestBody = buildBody(from, stops, travelMode = "DRIVE", options = options),
                androidIdentity = androidIdentity,
                connectionFactory = connectionFactory,
            )
        }
        val primary = executeRequest(
            apiKey = apiKey,
            requestBody = buildBody(from, stops, travelMode = "TWO_WHEELER", options = options),
            androidIdentity = androidIdentity,
            connectionFactory = connectionFactory,
        )
        // `TWO_WHEELER` is only supported in select countries; fall back to `DRIVE`.
        if (primary is RouteOutcome.Failure &&
            (primary.error == RouteError.ZERO_RESULTS || primary.error == RouteError.INVALID_REQUEST)
        ) {
            AppLog.i(TAG) { "Routes TWO_WHEELER unavailable (${primary.error}); retrying with DRIVE" }
            return executeRequest(
                apiKey = apiKey,
                requestBody = buildBody(from, stops, travelMode = "DRIVE", options = options),
                androidIdentity = androidIdentity,
                connectionFactory = connectionFactory,
            )
        }
        return primary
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
        apiKey: String,
        requestBody: String,
        androidIdentity: GoogleAndroidAppIdentity? = null,
        connectionFactory: GoogleUrlConnectionFactory = GoogleHttpTransport.defaultFactory,
    ): RouteOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = connectionFactory.open(ROUTES_ENDPOINT).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-Goog-Api-Key", apiKey.trim())
                setRequestProperty("X-Goog-FieldMask", ROUTES_FIELD_MASK)
                applyAndroidHeaders(this, androidIdentity)
            }
            conn.outputStream.use { it.write(requestBody.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.use { RouterSupport.readBoundedUtf8(it) }
                parseOutcome(body)
            } else {
                val err = conn.errorStream?.use {
                    RouterSupport.readBoundedUtf8(it, maxBytes = RouterSupport.MAX_ERROR_RESPONSE_BYTES)
                }.orEmpty()
                val redacted = LogRedactor.redact(err)
                AppLog.w(TAG, "Routes API HTTP $code: $redacted")
                val parsed = runCatching { parseOutcome(err) }.getOrNull()
                if (parsed is RouteOutcome.Failure && parsed.error != RouteError.ZERO_RESULTS) {
                    parsed
                } else {
                    RouteOutcome.Failure(
                        RouterSupport.mapHttpError(code),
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

    internal fun buildBody(
        from: GeoPoint,
        stops: List<GeoPoint>,
        travelMode: String = "TWO_WHEELER",
        options: RouteOptions = RouteOptions(),
    ): String =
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
            if (options.avoidTolls || options.avoidHighways || options.avoidFerries) {
                put("routeModifiers", JSONObject().apply {
                    if (options.avoidTolls) put("avoidTolls", true)
                    if (options.avoidHighways) put("avoidHighways", true)
                    if (options.avoidFerries) put("avoidFerries", true)
                })
            }
            put("travelMode", travelMode)
            put("routingPreference", "TRAFFIC_AWARE")
            put("polylineQuality", "HIGH_QUALITY")
            // Routes API v2 rejects computeAlternativeRoutes=true when intermediates are present.
            put("computeAlternativeRoutes", stops.size <= 1)
            put("languageCode", "en-US")
        }.toString()

    internal fun parseOutcome(json: String): RouteOutcome {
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

        val parsedRoutes = ArrayList<Route>(minOf(routes.length(), RouterSupport.MAX_ROUTE_OPTIONS))
        for (ri in 0 until routes.length()) {
            if (parsedRoutes.size >= RouterSupport.MAX_ROUTE_OPTIONS) break
            val parsed = parseRoute(routes.getJSONObject(ri)) ?: continue
            if (parsedRoutes.none { it.geometry == parsed.geometry }) {
                parsedRoutes.add(parsed)
            }
        }
        if (parsedRoutes.isEmpty()) {
            return RouteOutcome.Failure(RouteError.ZERO_RESULTS, "Route geometry is empty.")
        }
        return RouteOutcome.Success(
            route = parsedRoutes.first(),
            alternatives = parsedRoutes.drop(1),
        )
    }

    private fun parseRoute(routeObj: JSONObject): Route? {
        val polyline = routeObj.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty()
        if (polyline.isEmpty()) {
            return null
        }
        val geometry = PolylineCodec.decode(polyline)
        if (geometry.size < 2) {
            return null
        }

        val cum = RouterSupport.buildCumulative(geometry)

        val legs = routeObj.optJSONArray("legs")
        var totalStaticSec = 0.0
        var totalTrafficSec = 0.0
        var totalDistMeters = 0.0
        val maneuvers = ArrayList<Maneuver>()

        if (legs != null) {
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                val trafficSec = parseDurationSeconds(leg.opt("duration"))
                val staticSec = parseDurationSeconds(leg.opt("staticDuration")).takeIf { it > 0.0 } ?: trafficSec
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

                        val type = ManeuverType.fromGoogle(maneuverToken, instruction)
                        val roundaboutExit = if (type.isRoundabout) {
                            navInstr?.optInt("roundaboutTurnNumber")?.takeIf { it > 0 }
                                ?: step.optInt("roundaboutTurnNumber").takeIf { it > 0 }
                                ?: ManeuverType.parseRoundaboutExit(instruction).takeIf { it > 0 }
                        } else null

                        maneuvers.add(
                            Maneuver(
                                type = type,
                                instruction = instruction,
                                location = p,
                                cumulativeMeters = RouterSupport.nearestCumulative(p, geometry, cum),
                                roundaboutExit = roundaboutExit,
                            )
                        )
                    }
                }
            }
        }

        val finalMeters = if (totalDistMeters > 0.0) totalDistMeters else cum.last()
        val summary = routeObj.optString("description").trim()
        AppLog.d(TAG) { "Parsed Route (Routes API): totalMeters=$finalMeters. Maneuvers count=${maneuvers.size}" }

        return Route(
            geometry = geometry,
            maneuvers = maneuvers,
            totalMeters = finalMeters,
            totalSeconds = totalTrafficSec,
            staticSeconds = totalStaticSec,
            cumulative = cum,
            summary = summary,
        )
    }

    /** Routes API v2 REST serializes protobuf Duration as `"123s"`, though object `{"seconds":"123"}` is also accepted. */
    private fun parseDurationSeconds(raw: Any?): Double {
        return when (raw) {
            is String -> raw.trim().removeSuffix("s").toDoubleOrNull() ?: 0.0
            is Number -> raw.toDouble()
            is JSONObject -> raw.optString("seconds", "0").toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }
}
