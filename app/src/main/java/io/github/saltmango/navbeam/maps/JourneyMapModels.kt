package io.github.saltmango.navbeam.maps

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.dash.render.Mercator
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Visual theme for the rendered shareable journey map poster image. */
enum class JourneyMapStyle(val label: String) {
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun fromPref(raw: String?): JourneyMapStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DARK
    }
}

/** Per-point telemetry stored alongside the encoded route polyline for gradient shading and GPX export. */
data class JourneyPointSample(
    val speedMps: Float,
    val altitudeM: Double? = null,
    val timeOffsetSec: Long = 0L,
)

/**
 * One saved journey map captured during a cast session with Tracker Mode enabled.
 * [trackPolyline] holds the thinned path; [samplesJson] stores aligned speed/altitude/time offsets;
 * [imageFileName] is a single-segment filename relative to `filesDir/saved_maps/`.
 */
data class JourneyMap(
    val id: Long = 0,
    val sid: String,
    val title: String,
    val notes: String = "",
    val startMs: Long,
    val endMs: Long,
    val distanceMeters: Double,
    val durationSec: Long,
    val movingDurationSec: Long = durationSec,
    val avgSpeedMps: Double,
    val maxSpeedMps: Double,
    val elevationGainM: Double? = null,
    val trackPolyline: String = "",
    val samplesJson: String = "",
    val startLat: Double = 0.0,
    val startLng: Double = 0.0,
    val endLat: Double = 0.0,
    val endLng: Double = 0.0,
    val startLocationName: String? = null,
    val endLocationName: String? = null,
    val imageFileName: String = "",
    val style: JourneyMapStyle = JourneyMapStyle.DARK,
    val routeColorArgb: Int = DEFAULT_ROUTE_COLOR_ARGB,
    val pointCount: Int = 0,
) {
    val distanceKm: Double get() = distanceMeters / 1000.0
    val avgSpeedKmh: Double get() = avgSpeedMps * 3.6
    val maxSpeedKmh: Double get() = maxSpeedMps * 3.6

    companion object {
        const val DEFAULT_ROUTE_COLOR_ARGB: Int = 0xFF38BDF8.toInt()
    }
}

/** Result emitted when a tracked cast session stops. */
sealed interface JourneyMapSaveResult {
    data class Saved(val map: JourneyMap) : JourneyMapSaveResult
    data object TooShort : JourneyMapSaveResult
}

/** Live tracker telemetry displayed while a cast session is recording. */
data class JourneyTrackerSnapshot(
    val active: Boolean = false,
    val distanceMeters: Double = 0.0,
    val durationSec: Long = 0L,
    val pointCount: Int = 0,
)

/** Compact JSON codec for aligned [JourneyPointSample] arrays with bounds and finiteness validation. */
object JourneySamplesCodec {
    private const val MAX_SAMPLES = 10_000

    fun encode(samples: List<JourneyPointSample>): String {
        val arr = JSONArray()
        val limit = samples.size.coerceAtMost(MAX_SAMPLES)
        for (i in 0 until limit) {
            val s = samples[i]
            val speed = if (s.speedMps.isFinite() && s.speedMps >= 0f) {
                ((s.speedMps * 100f).roundToInt() / 100.0)
            } else {
                0.0
            }
            val alt: Any = s.altitudeM?.takeIf { it.isFinite() && it in -500.0..10_000.0 }?.let {
                ((it * 10.0).roundToInt() / 10.0)
            } ?: JSONObject.NULL
            val dt = s.timeOffsetSec.coerceAtLeast(0L)
            arr.put(JSONArray().put(speed).put(alt).put(dt))
        }
        return arr.toString()
    }

    fun decode(raw: String): List<JourneyPointSample> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val count = arr.length().coerceAtMost(MAX_SAMPLES)
            ArrayList<JourneyPointSample>(count).apply {
                for (i in 0 until count) {
                    val item = arr.optJSONArray(i) ?: continue
                    val speed = item.optDouble(0, 0.0)
                    val safeSpeed = if (speed.isFinite() && speed >= 0.0) speed.toFloat() else 0f
                    val alt = if (item.isNull(1)) {
                        null
                    } else {
                        item.optDouble(1).takeIf { it.isFinite() && it in -500.0..10_000.0 }
                    }
                    val dt = item.optLong(2, 0L).coerceAtLeast(0L)
                    add(JourneyPointSample(speedMps = safeSpeed, altitudeM = alt, timeOffsetSec = dt))
                }
            }
        }.getOrDefault(emptyList())
    }
}

/** Pure Kotlin Web Mercator framing, scale-bar, title, and speed-gradient helpers for journey maps. */
object JourneyMapMath {

    data class Bounds(
        val minLat: Double,
        val maxLat: Double,
        val minLng: Double,
        val maxLng: Double,
    ) {
        val centerLat: Double get() = (minLat + maxLat) / 2.0
        val centerLng: Double get() = (minLng + maxLng) / 2.0
    }

    data class MapViewport(
        val centerLat: Double,
        val centerLng: Double,
        val zoom: Int,
        val worldScaleFactor: Double,
        val widthPx: Float,
        val heightPx: Float,
    ) {
        private val centerTileX = Mercator.lngToTileX(centerLng, zoom)
        private val centerTileY = Mercator.latToTileY(centerLat, zoom)
        private val tilePx = Mercator.TILE_SIZE * worldScaleFactor

        fun project(lat: Double, lng: Double): Pair<Float, Float> {
            val x = (Mercator.lngToTileX(lng, zoom) - centerTileX) * tilePx + widthPx / 2.0
            val y = (Mercator.latToTileY(lat, zoom) - centerTileY) * tilePx + heightPx / 2.0
            return x.toFloat() to y.toFloat()
        }

        fun metersPerPixel(): Double {
            val clampedLat = centerLat.coerceIn(-85.0, 85.0)
            val baseMpp = 156_543.03392 * cos(Math.toRadians(clampedLat)) / 2.0.pow(zoom.toDouble())
            return baseMpp / worldScaleFactor
        }
    }

    data class ScaleBarSpec(
        val widthPx: Float,
        val label: String,
    )

    fun computeBounds(points: List<GeoPoint>): Bounds? {
        if (points.isEmpty()) return null
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY
        for (p in points) {
            if (!p.lat.isFinite() || !p.lng.isFinite()) continue
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lng < minLng) minLng = p.lng
            if (p.lng > maxLng) maxLng = p.lng
        }
        if (!minLat.isFinite() || !maxLat.isFinite()) return null
        return Bounds(
            minLat = minLat.coerceIn(-85.0, 85.0),
            maxLat = maxLat.coerceIn(-85.0, 85.0),
            minLng = minLng.coerceIn(-180.0, 180.0),
            maxLng = maxLng.coerceIn(-180.0, 180.0),
        )
    }

    /**
     * Fits [points] inside `[widthPx] x [heightPx]` with asymmetric vertical padding so the top
     * header and bottom stats fade never cover the route track.
     */
    fun fitViewport(
        points: List<GeoPoint>,
        widthPx: Float,
        heightPx: Float,
        padLeftPx: Float = widthPx * 0.12f,
        padRightPx: Float = widthPx * 0.12f,
        padTopPx: Float = heightPx * 0.16f,
        padBottomPx: Float = heightPx * 0.12f,
        integerScale: Boolean = false,
        maxZoom: Int = 17,
        minZoom: Int = 3,
    ): MapViewport {
        val bounds = computeBounds(points) ?: return MapViewport(0.0, 0.0, 14, 1.0, widthPx, heightPx)
        val availW = (widthPx - padLeftPx - padRightPx).coerceAtLeast(32f).toDouble()
        val availH = (heightPx - padTopPx - padBottomPx).coerceAtLeast(32f).toDouble()

        val normMinX = Mercator.lngToTileX(bounds.minLng, 0)
        val normMaxX = Mercator.lngToTileX(bounds.maxLng, 0)
        val normMinY = Mercator.latToTileY(bounds.maxLat, 0)
        val normMaxY = Mercator.latToTileY(bounds.minLat, 0)

        val spanX = max(normMaxX - normMinX, 1e-6)
        val spanY = max(normMaxY - normMinY, 1e-6)

        val zX = ln(availW / (spanX * Mercator.TILE_SIZE)) / ln(2.0)
        val zY = ln(availH / (spanY * Mercator.TILE_SIZE)) / ln(2.0)
        val rawZoom = minOf(zX, zY).coerceIn(minZoom.toDouble(), maxZoom.toDouble())
        val baseZoom = if (integerScale) {
            floor(rawZoom).toInt().coerceIn(minZoom, maxZoom)
        } else {
            rawZoom.toInt().coerceIn(minZoom, maxZoom)
        }
        val scaleFactor = if (integerScale) 1.0 else 2.0.pow(rawZoom - baseZoom)

        // Shift center slightly so route sits centered inside the un-occluded padded box.
        val centerNormX = (normMinX + normMaxX) / 2.0
        val centerNormY = (normMinY + normMaxY) / 2.0
        val offsetPxX = (padRightPx - padLeftPx) / 2.0
        val offsetPxY = (padBottomPx - padTopPx) / 2.0
        val worldPx = Mercator.TILE_SIZE * 2.0.pow(baseZoom.toDouble()) * scaleFactor
        val shiftedNormX = (centerNormX + offsetPxX / worldPx).coerceIn(0.0, 1.0)
        val shiftedNormY = (centerNormY + offsetPxY / worldPx).coerceIn(0.001, 0.999)

        return MapViewport(
            centerLat = Mercator.tileYToLat(shiftedNormY, 0),
            centerLng = Mercator.tileXToLng(shiftedNormX, 0),
            zoom = baseZoom,
            worldScaleFactor = scaleFactor,
            widthPx = widthPx,
            heightPx = heightPx,
        )
    }

    /** Picks a crisp human-friendly scale bar width and label matching [units]. */
    fun computeScaleBar(
        metersPerPixel: Double,
        targetWidthPx: Float = 150f,
        units: String = "Kilometres",
    ): ScaleBarSpec? {
        if (!metersPerPixel.isFinite() || metersPerPixel <= 0.0) return null
        val imperial = units.equals("Miles", ignoreCase = true)
        val rawMeters = metersPerPixel * targetWidthPx
        return if (imperial) {
            val feetSteps = listOf(100.0, 200.0, 500.0, 1000.0, 2640.0, 5280.0, 10560.0, 26400.0, 52800.0, 132000.0)
            val rawFeet = rawMeters * 3.28084
            val chosenFt = feetSteps.lastOrNull { it <= rawFeet } ?: feetSteps.first()
            val widthPx = ((chosenFt / 3.28084) / metersPerPixel).toFloat().coerceIn(48f, 260f)
            val label = when {
                chosenFt >= 5280.0 -> {
                    val mi = chosenFt / 5280.0
                    if (abs(mi - mi.roundToInt()) < 0.01) "${mi.roundToInt()} mi" else "%.1f mi".format(Locale.US, mi)
                }
                chosenFt >= 2640.0 -> "0.5 mi"
                else -> "${chosenFt.roundToInt()} ft"
            }
            ScaleBarSpec(widthPx = widthPx, label = label)
        } else {
            val meterSteps = listOf(50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10_000.0, 20_000.0, 50_000.0)
            val chosenM = meterSteps.lastOrNull { it <= rawMeters } ?: meterSteps.first()
            val widthPx = (chosenM / metersPerPixel).toFloat().coerceIn(48f, 260f)
            val label = if (chosenM >= 1000.0) "${(chosenM / 1000.0).roundToInt()} km" else "${chosenM.roundToInt()} m"
            ScaleBarSpec(widthPx = widthPx, label = label)
        }
    }

    /** Generates a friendly default journey title based on local start time. */
    fun defaultTitle(startMs: Long, timeZoneOffsetMinutes: Int? = null): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startMs
            if (timeZoneOffsetMinutes != null) {
                set(Calendar.ZONE_OFFSET, timeZoneOffsetMinutes * 60_000)
                set(Calendar.DST_OFFSET, 0)
            }
        }
        return when (cal.get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Morning Journey"
            in 12..16 -> "Afternoon Journey"
            in 17..20 -> "Evening Journey"
            else -> "Night Journey"
        }
    }

    /**
     * Maps normalized speed `[0f..1f]` onto a high-contrast athletic heatmap ramp:
     * dark mode uses cyan → emerald → amber → vivid coral; light mode uses royal blue → teal → amber → crimson.
     */
    fun speedGradientColor(fraction: Float, style: JourneyMapStyle): Int {
        val t = fraction.coerceIn(0f, 1f)
        val stops = if (style == JourneyMapStyle.DARK) {
            intArrayOf(
                0xFF22D3EE.toInt(), // cyan
                0xFF34D399.toInt(), // emerald
                0xFFFBBF24.toInt(), // amber
                0xFFFF6B35.toInt(), // vivid orange-coral
            )
        } else {
            intArrayOf(
                0xFF2563EB.toInt(), // royal blue
                0xFF059669.toInt(), // emerald
                0xFFD97706.toInt(), // deep amber
                0xFFDC2626.toInt(), // crimson
            )
        }
        val scaled = t * (stops.size - 1)
        val idx = floor(scaled).toInt().coerceIn(0, stops.size - 2)
        val next = (idx + 1).coerceAtMost(stops.size - 1)
        val local = scaled - idx
        return lerpArgb(stops[idx], stops[next], local)
    }

    fun formatDistance(distanceMeters: Double, units: String): Pair<String, String> {
        val km = (distanceMeters / 1000.0).coerceAtLeast(0.0)
        return if (units.equals("Miles", ignoreCase = true)) {
            val mi = km * 0.621371
            val num = if (mi >= 100.0) "%.0f".format(Locale.US, mi) else "%.2f".format(Locale.US, mi)
            num to "mi"
        } else {
            val num = if (km >= 100.0) "%.0f".format(Locale.US, km) else "%.2f".format(Locale.US, km)
            num to "km"
        }
    }

    fun formatSpeed(speedMps: Double, units: String): String {
        val safe = speedMps.coerceAtLeast(0.0)
        return if (units.equals("Miles", ignoreCase = true)) {
            "${(safe * 2.23694).roundToInt()} mph"
        } else {
            "${(safe * 3.6).roundToInt()} km/h"
        }
    }

    fun formatElevation(meters: Double, units: String): String {
        val safe = meters.coerceAtLeast(0.0)
        return if (units.equals("Miles", ignoreCase = true)) {
            "+${(safe * 3.28084).roundToInt()} ft"
        } else {
            "+${safe.roundToInt()} m"
        }
    }

    fun formatDuration(durationSec: Long): String {
        val safe = durationSec.coerceAtLeast(0L)
        val h = safe / 3600L
        val m = (safe % 3600L) / 60L
        val s = safe % 60L
        return when {
            h > 0L -> "${h}h ${m}m"
            m > 0L -> "${m}m ${s.toString().padStart(2, '0')}s"
            else -> "${s}s"
        }
    }

    /** Restricts exported image or GPX filenames to safe single-segment names. */
    fun sanitizeFileStem(raw: String, fallback: String = "navbeam-journey"): String {
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.', '_')
            .take(48)
        return cleaned.ifBlank { fallback }
    }

    /** Normalizes a stored single-segment filename against path traversal. */
    fun isSafeImageFileName(name: String): Boolean {
        if (name.isBlank() || name.length > 80) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        return name.endsWith(".png", ignoreCase = true) &&
            name.matches(Regex("[A-Za-z0-9._-]+"))
    }

    /** Computes nice tile coordinate bounds covering `[viewport]` with a 1-tile safety margin. */
    fun visibleTileRange(viewport: MapViewport): IntArray {
        val scale = viewport.worldScaleFactor
        val halfW = viewport.widthPx / (2.0 * Mercator.TILE_SIZE * scale)
        val halfH = viewport.heightPx / (2.0 * Mercator.TILE_SIZE * scale)
        val cx = Mercator.lngToTileX(viewport.centerLng, viewport.zoom)
        val cy = Mercator.latToTileY(viewport.centerLat, viewport.zoom)
        val maxTile = (1 shl viewport.zoom) - 1
        val minX = floor(cx - halfW).toInt()
        val maxX = ceil(cx + halfW).toInt()
        val minY = floor(cy - halfH).toInt().coerceIn(0, maxTile)
        val maxY = ceil(cy + halfH).toInt().coerceIn(0, maxTile)
        return intArrayOf(minX, maxX, minY, maxY)
    }

    private fun lerpArgb(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val aa = (a ushr 24) and 0xFF
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF
        val ba = (b ushr 24) and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF
        val oa = (aa + (ba - aa) * f).roundToInt().coerceIn(0, 255)
        val or = (ar + (br - ar) * f).roundToInt().coerceIn(0, 255)
        val og = (ag + (bg - ag) * f).roundToInt().coerceIn(0, 255)
        val ob = (ab + (bb - ab) * f).roundToInt().coerceIn(0, 255)
        return (oa shl 24) or (or shl 16) or (og shl 8) or ob
    }
}

/** Pure Kotlin GPX 1.1 serializer for exporting saved journey tracks. */
object GpxExporter {
    private val ISO_UTC = DateTimeFormatter.ISO_INSTANT

    fun toGpx(
        map: JourneyMap,
        points: List<GeoPoint>,
        samples: List<JourneyPointSample>,
    ): String {
        val title = escapeXml(map.title.ifBlank { "NavBeam Journey" })
        val descParts = buildList {
            if (!map.startLocationName.isNullOrBlank() || !map.endLocationName.isNullOrBlank()) {
                val from = map.startLocationName?.takeIf { it.isNotBlank() } ?: "Start"
                val to = map.endLocationName?.takeIf { it.isNotBlank() } ?: "Finish"
                add("$from to $to")
            }
            if (map.notes.isNotBlank()) add(map.notes)
        }
        val startTimeIso = ISO_UTC.format(Instant.ofEpochMilli(map.startMs).atOffset(ZoneOffset.UTC))

        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine(
                """<gpx version="1.1" creator="NavBeam" xmlns="http://www.topografix.com/GPX/1/1">"""
            )
            appendLine("  <metadata>")
            appendLine("    <name>$title</name>")
            if (descParts.isNotEmpty()) {
                appendLine("    <desc>${escapeXml(descParts.joinToString(" - "))}</desc>")
            }
            appendLine("    <time>$startTimeIso</time>")
            appendLine("  </metadata>")
            appendLine("  <trk>")
            appendLine("    <name>$title</name>")
            appendLine("    <trkseg>")
            points.forEachIndexed { i, p ->
                val sample = samples.getOrNull(i)
                val ts = ISO_UTC.format(
                    Instant.ofEpochMilli(map.startMs + ((sample?.timeOffsetSec ?: 0L) * 1000L))
                        .atOffset(ZoneOffset.UTC)
                )
                val latStr = String.format(Locale.US, "%.6f", p.lat)
                val lngStr = String.format(Locale.US, "%.6f", p.lng)
                appendLine("""      <trkpt lat="$latStr" lon="$lngStr">""")
                sample?.altitudeM?.takeIf { it.isFinite() }?.let { ele ->
                    appendLine("        <ele>${String.format(Locale.US, "%.1f", ele)}</ele>")
                }
                appendLine("        <time>$ts</time>")
                appendLine("      </trkpt>")
            }
            appendLine("    </trkseg>")
            appendLine("  </trk>")
            appendLine("</gpx>")
        }
    }

    internal fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (ch == '\n' || ch == '\r' || ch == '\t' || ch.code >= 0x20) append(ch)
            }
        }
    }
}
