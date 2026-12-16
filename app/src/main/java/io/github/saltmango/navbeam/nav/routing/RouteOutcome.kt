package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.GeoPoint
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
    data class Success(
        val route: Route,
        val alternatives: List<Route> = emptyList(),
    ) : RouteOutcome() {
        /** Primary [route] at index 0 followed by up to 2 [alternatives]. */
        val allRoutes: List<Route>
            get() = buildList(1 + alternatives.size) {
                add(route)
                for (alt in alternatives) {
                    if (size >= RouterSupport.MAX_ROUTE_OPTIONS) break
                    add(alt)
                }
            }
    }

    data class Failure(val error: RouteError, val message: String) : RouteOutcome()
}

internal object RouterSupport {
    const val MAX_ROUTE_OPTIONS = 3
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
