package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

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

internal object RouterSupport {
    const val MAX_ROUTE_RESPONSE_BYTES = 4 * 1024 * 1024
    const val MAX_ERROR_RESPONSE_BYTES = 64 * 1024

    fun isValidPoint(p: GeoPoint): Boolean =
        p.lat.isFinite() && p.lng.isFinite() && p.lat in -90.0..90.0 && p.lng in -180.0..180.0

    fun mapHttpError(code: Int): RouteError = when (code) {
        401, 403 -> RouteError.REQUEST_DENIED
        429 -> RouteError.OVER_QUERY_LIMIT
        400 -> RouteError.INVALID_REQUEST
        else -> RouteError.HTTP_ERROR
    }

    /** Builds cumulative distance array parallel to [geometry]. */
    fun buildCumulative(geometry: List<GeoPoint>): DoubleArray {
        val cum = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) {
            cum[i] = cum[i - 1] + GeoPoint.distMeters(geometry[i - 1], geometry[i])
        }
        return cum
    }

    /** Cumulative distance of the geometry vertex nearest to a maneuver location. */
    fun nearestCumulative(p: GeoPoint, geom: List<GeoPoint>, cum: DoubleArray): Double {
        var best = 0.0
        var bestD = Double.MAX_VALUE
        for (i in geom.indices) {
            val d = GeoPoint.distMeters(p, geom[i])
            if (d < bestD) {
                bestD = d
                best = cum[i]
            }
        }
        return best
    }

    fun readBoundedUtf8(stream: InputStream, maxBytes: Int = MAX_ROUTE_RESPONSE_BYTES): String {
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

/**
 * Fetches road routes using the active [MapProviderMode].
 * Dispatches to [GoogleDirectionsRouter] or [GoogleRoutesRouter] using provider-specific API keys.
 */
open class RouteRouter(
    private val activeModeProvider: () -> MapProviderMode,
    private val apiKeyProvider: (MapProviderMode) -> String,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val directionsFetcher: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome = GoogleDirectionsRouter::fetch,
    private val routesFetcher: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome = GoogleRoutesRouter::fetch,
    private val osmFetcher: ((GeoPoint, List<GeoPoint>) -> RouteOutcome)? = null,
) {
    companion object {
        private const val TAG = "RouteRouter"
    }

    open suspend fun route(from: GeoPoint, to: GeoPoint): Route? =
        route(from, listOf(to))

    open suspend fun route(from: GeoPoint, stops: List<GeoPoint>): Route? =
        (routeWithOutcome(from, stops) as? RouteOutcome.Success)?.route

    open suspend fun routeWithOutcome(
        from: GeoPoint,
        stops: List<GeoPoint>,
        mode: MapProviderMode = activeModeProvider(),
        dispatcher: CoroutineDispatcher = dispatchers.networking,
    ): RouteOutcome = withContext(dispatcher) {
        if (stops.isEmpty()) {
            return@withContext RouteOutcome.Failure(RouteError.INVALID_REQUEST, "No destination provided.")
        }
        if (!RouterSupport.isValidPoint(from) || stops.any { !RouterSupport.isValidPoint(it) }) {
            return@withContext RouteOutcome.Failure(RouteError.INVALID_REQUEST, "Invalid route coordinates.")
        }

        when (mode) {
            MapProviderMode.DIRECTIONS -> {
                val apiKey = apiKeyProvider(MapProviderMode.DIRECTIONS)
                if (apiKey.isBlank()) {
                    AppLog.w(TAG, "Directions API key is missing")
                    return@withContext RouteOutcome.Failure(
                        RouteError.MISSING_API_KEY,
                        "Directions API key is missing. Add it in Menu settings.",
                    )
                }
                directionsFetcher(apiKey, from, stops)
            }

            MapProviderMode.ROUTES -> {
                val apiKey = apiKeyProvider(MapProviderMode.ROUTES)
                if (apiKey.isBlank()) {
                    AppLog.w(TAG, "Routes API key is missing")
                    return@withContext RouteOutcome.Failure(
                        RouteError.MISSING_API_KEY,
                        "Routes API key is missing. Add it in Menu settings.",
                    )
                }
                routesFetcher(apiKey, from, stops)
            }

            MapProviderMode.OSM -> {
                osmFetcher?.invoke(from, stops) ?: RouteOutcome.Failure(
                    RouteError.PROVIDER_UNAVAILABLE,
                    "Offline OSM turn-by-turn routing engine is not installed in this build yet. Load a saved offline route or switch to Directions / Routes.",
                )
            }
        }
    }
}

/**
 * Probes the Google Directions or Routes endpoint with a minimal local route request to verify
 * that an API key is valid and authorized for the selected [MapProviderMode] before saving it.
 */
object GoogleApiKeyVerifier {
    internal val PROBE_FROM = GeoPoint(12.9716, 77.5946)
    internal val PROBE_TO = GeoPoint(12.9726, 77.5956)

    fun verify(
        mode: MapProviderMode,
        apiKey: String,
        directionsFetcher: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome = GoogleDirectionsRouter::fetch,
        routesFetcher: (String, GeoPoint, List<GeoPoint>) -> RouteOutcome = GoogleRoutesRouter::fetch,
    ): RouteOutcome {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            return RouteOutcome.Failure(
                RouteError.MISSING_API_KEY,
                "Please enter a ${mode.displayName} key.",
            )
        }
        return when (mode) {
            MapProviderMode.DIRECTIONS -> directionsFetcher(trimmed, PROBE_FROM, listOf(PROBE_TO))
            MapProviderMode.ROUTES -> routesFetcher(trimmed, PROBE_FROM, listOf(PROBE_TO))
            MapProviderMode.OSM -> RouteOutcome.Failure(
                RouteError.INVALID_REQUEST,
                "OSM does not require an API key.",
            )
        }
    }
}
