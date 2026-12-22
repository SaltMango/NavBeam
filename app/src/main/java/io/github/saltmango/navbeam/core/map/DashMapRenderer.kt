package io.github.saltmango.navbeam.core.map

import android.graphics.Canvas
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.sqrt

/** Renders the provider's map into the existing off-screen dash frame. */
interface DashMapRenderer {
    val prefetchProgress: StateFlow<PrefetchProgress>

    fun prefetch(lat: Double, lng: Double, fromLat: Double? = null, fromLng: Double? = null)
    fun prefetchZoom(lat: Double, lng: Double, zoom: Int)
    fun prefetchRoute(route: List<GeoPoint>)
    fun prefetchRoute(route: List<GeoPoint>, persistent: Boolean) {
        prefetchRoute(route)
    }
    /** Allows async renderers to settle before locking the hardware Surface canvas. */
    fun prepareFrame(frame: DashMapFrame) = Unit
    fun draw(canvas: Canvas, frame: DashMapFrame)
    /** Advances when asynchronous provider work makes another frame ready. */
    val revision: Long get() = 0
    fun onStreamStopped() = Unit
    fun activate() = Unit
    fun release()
}

data class PrefetchProgress(
    val isDownloading: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
) {
    val percentage: Int get() = if (total > 0) ((completed.toFloat() / total) * 100).coerceIn(0f, 100f).toInt() else 100
}

data class DashMapFrame(
    val centerLat: Double,
    val centerLng: Double,
    val zoom: Int,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val headingUp: Boolean = false,
    val heading: Float = 0f,
    val riderLat: Double? = null,
    val riderLng: Double? = null,
    val destLat: Double? = null,
    val destLng: Double? = null,
    val destName: String? = null,
    val route: List<GeoPoint> = emptyList(),
    val maneuverText: String? = null,
    val remainingText: String? = null,
    val tilt3d: Boolean = false,
    val etaPrimary: String? = null,
    val etaSecondary: String? = null,
    val gpsWeak: Boolean = false,
    val gpsLost: Boolean = false,
    val routeColor: Int? = null,
    val routeWidth: Float? = null,
    val routeAnimated: Boolean = false,
    val routeAnimPhase: Float = 0f,
    val incomingCallCaller: String? = null,
    val fuelRangeText: String? = null,
    val lowFuel: Boolean = false,
    val speedText: String? = null,
    val displayShape: DisplayShape? = null,
    val mapStyle: DashMapStyle = DashMapStyle.Day,
)

enum class DashMapStyle { Day, Night }

enum class DashStylePreference {
    Day, Night, Auto;

    fun resolve(systemNight: Boolean): DashMapStyle =
        if (this == Night || this == Auto && systemNight) DashMapStyle.Night else DashMapStyle.Day
}

/**
 * Circle geometry for round or upper-dome dash displays (`DisplayShape.CIRCLE`).
 *
 * When `width > height` (e.g., K1G 526×300), the active frame forms the upper dome of a circle
 * of diameter `width` centered at `(width / 2, width / 2)`. When square (`width == height`),
 * it forms a centered full circle of diameter `minOf(width, height)`.
 */
internal data class DashCircleGeometry(
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val isTopDome: Boolean,
) {
    val topInset: Float get() = if (isTopDome) 24f else radius * 0.22f
    val bottomInset: Float get() = if (isTopDome) 6f else radius * 0.22f
}

internal fun dashCircleGeometry(width: Int, height: Int): DashCircleGeometry {
    val isTopDome = width > height
    val radius = if (isTopDome) width / 2f else minOf(width, height) / 2f
    val centerY = if (isTopDome) width / 2f else height / 2f
    return DashCircleGeometry(
        centerX = width / 2f,
        centerY = centerY,
        radius = radius,
        isTopDome = isTopDome,
    )
}

/** Width available to a HUD rectangle at vertical span `[top, bottom]` after allowing for a circular bezel. */
internal fun hudHalfWidth(width: Int, height: Int, top: Float, bottom: Float, circle: Boolean): Float {
    if (!circle) return width / 2f - 8f
    val geom = dashCircleGeometry(width, height)
    val radius = (geom.radius - 8f).coerceAtLeast(0f)
    val edge = maxOf(abs(top - geom.centerY), abs(bottom - geom.centerY))
    return sqrt((radius * radius - edge * edge).coerceAtLeast(0f))
}
