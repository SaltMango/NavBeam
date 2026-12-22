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
    val osmMapTheme: OsmMapTheme? = null,
)

enum class DashMapStyle { Day, Night }

enum class DashStylePreference {
    Day, Night, Auto;

    fun resolve(systemNight: Boolean): DashMapStyle =
        if (this == Night || this == Auto && systemNight) DashMapStyle.Night else DashMapStyle.Day
}

/** OSM / MapLibre vector map themes applied identically to phone preview and dash stream. */
enum class OsmMapTheme(
    val displayName: String,
    val subtitle: String,
    val isDark: Boolean,
    val assetPath: String,
    val recolorBaseLayers: Boolean,
    val hasWater: Boolean,
    val landColorHex: String,
    val waterColorHex: String,
    val localCasingColorHex: String,
    val localRoadColorHex: String,
    val mainCasingColorHex: String,
    val mainRoadColorHex: String,
    val textColorHex: String,
    val textHaloColorHex: String,
    val landColorArgb: Int,
    val waterColorArgb: Int,
    val roadColorArgb: Int,
) {
    VOYAGER(
        displayName = "Voyager",
        subtitle = "Classic OSM",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#f3f0df",
        waterColorHex = "#82c9ed",
        localCasingColorHex = "#485261",
        localRoadColorHex = "#ffffff",
        mainCasingColorHex = "#485261",
        mainRoadColorHex = "#ffb72b",
        textColorHex = "#142236",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xfff3f0df.toInt(),
        waterColorArgb = 0xff82c9ed.toInt(),
        roadColorArgb = 0xffffb72b.toInt(),
    ),
    POSITRON(
        displayName = "Positron",
        subtitle = "Minimal light",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#f2f4f7",
        waterColorHex = "#c8dceb",
        localCasingColorHex = "#cbd5e1",
        localRoadColorHex = "#ffffff",
        mainCasingColorHex = "#94a3b8",
        mainRoadColorHex = "#ffffff",
        textColorHex = "#334155",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xfff2f4f7.toInt(),
        waterColorArgb = 0xffc8dceb.toInt(),
        roadColorArgb = 0xff94a3b8.toInt(),
    ),
    TONER(
        displayName = "Toner",
        subtitle = "High contrast",
        isDark = false,
        assetPath = "osm/dash_day.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#ffffff",
        waterColorHex = "#d6dbe0",
        localCasingColorHex = "#9ca3af",
        localRoadColorHex = "#4b5563",
        mainCasingColorHex = "#000000",
        mainRoadColorHex = "#111827",
        textColorHex = "#000000",
        textHaloColorHex = "#ffffff",
        landColorArgb = 0xffffffff.toInt(),
        waterColorArgb = 0xffd6dbe0.toInt(),
        roadColorArgb = 0xff111827.toInt(),
    ),
    DARK_MATTER(
        displayName = "Dark Matter",
        subtitle = "Sleek dark",
        isDark = true,
        assetPath = "osm/dash_night.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#070b10",
        waterColorHex = "#102d42",
        localCasingColorHex = "#10151b",
        localRoadColorHex = "#586778",
        mainCasingColorHex = "#10151b",
        mainRoadColorHex = "#b08b49",
        textColorHex = "#c7d3df",
        textHaloColorHex = "#080c11",
        landColorArgb = 0xff070b10.toInt(),
        waterColorArgb = 0xff102d42.toInt(),
        roadColorArgb = 0xffb08b49.toInt(),
    ),
    MIDNIGHT(
        displayName = "Midnight",
        subtitle = "Deep night",
        isDark = true,
        assetPath = "osm/dash_night.json",
        recolorBaseLayers = true,
        hasWater = true,
        landColorHex = "#08111e",
        waterColorHex = "#0f2744",
        localCasingColorHex = "#0c1829",
        localRoadColorHex = "#304d73",
        mainCasingColorHex = "#0a1526",
        mainRoadColorHex = "#3b82f6",
        textColorHex = "#dce8f8",
        textHaloColorHex = "#060d18",
        landColorArgb = 0xff08111e.toInt(),
        waterColorArgb = 0xff0f2744.toInt(),
        roadColorArgb = 0xff3b82f6.toInt(),
    ),
    DASH_DAY(
        displayName = "Dash Day",
        subtitle = "Roads only",
        isDark = false,
        assetPath = "osm/dash_roads_day.json",
        recolorBaseLayers = false,
        hasWater = false,
        landColorHex = "#FFFFFF",
        waterColorHex = "#FFD400",
        localCasingColorHex = "#444444",
        localRoadColorHex = "#FFFFFF",
        mainCasingColorHex = "#000000",
        mainRoadColorHex = "#FF6B00",
        textColorHex = "#000000",
        textHaloColorHex = "#FFFFFF",
        landColorArgb = 0xffffffff.toInt(),
        waterColorArgb = 0xffffd400.toInt(),
        roadColorArgb = 0xffff6b00.toInt(),
    ),
    DASH_NIGHT(
        displayName = "Dash Night",
        subtitle = "Roads only",
        isDark = true,
        assetPath = "osm/dash_roads_night.json",
        recolorBaseLayers = false,
        hasWater = false,
        landColorHex = "#000000",
        waterColorHex = "#D4A017",
        localCasingColorHex = "#111111",
        localRoadColorHex = "#3A3F47",
        mainCasingColorHex = "#111111",
        mainRoadColorHex = "#E65C00",
        textColorHex = "#E6E6E6",
        textHaloColorHex = "#000000",
        landColorArgb = 0xff000000.toInt(),
        waterColorArgb = 0xffd4a017.toInt(),
        roadColorArgb = 0xffe65c00.toInt(),
    ),
    ;

    companion object {
        fun defaultFor(style: DashMapStyle): OsmMapTheme =
            if (style == DashMapStyle.Night) DARK_MATTER else VOYAGER

        fun fromPref(raw: String?): OsmMapTheme? =
            entries.find { it.name.equals(raw, ignoreCase = true) }

        fun resolve(selected: OsmMapTheme?, style: DashMapStyle): OsmMapTheme =
            selected ?: defaultFor(style)
    }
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
