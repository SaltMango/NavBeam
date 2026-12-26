package io.github.saltmango.navbeam.maps

import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavBeamDb
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.routing.PolylineCodec

/**
 * Accumulates filtered GPS fixes while Cast Tracker Mode is active and emits a [JourneyMap]
 * when tracking stops. Designed to be driven from a single coroutine or guarded by caller lock.
 */
class JourneyMapRecorder(
    private val timeSource: TimeSource = AndroidTimeSource,
    private val newSid: () -> String = NavBeamDb::newSid,
) {
    private val points = ArrayList<GeoPoint>()
    private val samples = ArrayList<JourneyPointSample>()
    private var recording = false
    private var startMs = 0L
    private var lastSampleMs = 0L
    private var lastPoint: GeoPoint? = null
    private var lastAcceptedAltM: Double? = null
    private var altitudeFixCount = 0
    private var elevationGainM = 0.0
    private var distanceM = 0.0
    private var movingMs = 0L
    private var maxSpeedMps = 0.0

    val isRecording: Boolean get() = recording

    fun start() {
        points.clear()
        samples.clear()
        startMs = timeSource.wallTimeMs()
        lastSampleMs = startMs
        lastPoint = null
        lastAcceptedAltM = null
        altitudeFixCount = 0
        elevationGainM = 0.0
        distanceM = 0.0
        movingMs = 0L
        maxSpeedMps = 0.0
        recording = true
    }

    fun add(
        lat: Double,
        lng: Double,
        speedMps: Float,
        accuracyM: Float,
        altitudeM: Double? = null,
        timeMs: Long = timeSource.wallTimeMs(),
    ): JourneyTrackerSnapshot? {
        if (!recording) return null
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return null
        }
        if (accuracyM.isFinite() && accuracyM > ACC_GATE_M) return null

        val safeSpeed = if (speedMps.isFinite() && speedMps >= 0f) speedMps else 0f
        val safeAlt = altitudeM?.takeIf { it.isFinite() && it in -500.0..10_000.0 }
        val point = GeoPoint(lat, lng)
        val prev = lastPoint
        if (prev == null) {
            points.add(point)
            samples.add(JourneyPointSample(speedMps = safeSpeed, altitudeM = safeAlt, timeOffsetSec = 0L))
            lastPoint = point
            lastSampleMs = timeMs
            if (safeAlt != null) {
                lastAcceptedAltM = safeAlt
                altitudeFixCount = 1
            }
            return snapshot(timeMs)
        }

        val stepM = GeoPoint.distMeters(prev, point)
        if (stepM < MIN_MOVE_M) return null

        if (points.size >= MAX_POINTS) {
            compactHalf()
        }

        val dtMs = (timeMs - lastSampleMs).coerceAtLeast(0L)
        val impliedSpeed = if (dtMs > 0L) stepM / (dtMs / 1000.0) else 0.0
        val effectiveSpeed = if (safeSpeed > 0f) safeSpeed.toDouble() else impliedSpeed

        if (effectiveSpeed >= STILL_SPEED_MPS) {
            distanceM += stepM
            if (dtMs in 1L..MAX_MOVING_GAP_MS) {
                movingMs += dtMs
            }
        }
        if (safeSpeed > maxSpeedMps && safeSpeed <= MAX_PLAUSIBLE_SPEED_MPS) {
            maxSpeedMps = safeSpeed.toDouble()
        }

        if (safeAlt != null) {
            val prevAlt = lastAcceptedAltM
            if (prevAlt == null) {
                lastAcceptedAltM = safeAlt
                altitudeFixCount++
            } else {
                val delta = safeAlt - prevAlt
                if (delta >= MIN_ELEV_DELTA_M) {
                    elevationGainM += delta
                    lastAcceptedAltM = safeAlt
                } else if (delta <= -MIN_ELEV_DELTA_M) {
                    lastAcceptedAltM = safeAlt
                }
                altitudeFixCount++
            }
        }

        points.add(point)
        val offsetSec = ((timeMs - startMs) / 1000L).coerceAtLeast(0L)
        samples.add(JourneyPointSample(speedMps = safeSpeed, altitudeM = safeAlt, timeOffsetSec = offsetSec))
        lastPoint = point
        lastSampleMs = timeMs
        return snapshot(timeMs)
    }

    fun snapshot(nowMs: Long = timeSource.wallTimeMs()): JourneyTrackerSnapshot =
        JourneyTrackerSnapshot(
            active = recording,
            distanceMeters = distanceM,
            durationSec = if (recording) ((nowMs - startMs) / 1000L).coerceAtLeast(0L) else 0L,
            pointCount = points.size,
        )

    /**
     * Completes the recording and returns a [JourneyMap], or `null` if fewer than 2 points were
     * accepted or total movement is under [MIN_JOURNEY_M].
     */
    fun stop(
        style: JourneyMapStyle = JourneyMapStyle.DARK,
        routeColorArgb: Int = JourneyMap.DEFAULT_ROUTE_COLOR_ARGB,
        title: String? = null,
    ): JourneyMap? {
        if (!recording) return null
        recording = false
        val endMs = timeSource.wallTimeMs().coerceAtLeast(startMs)
        val durationSec = ((endMs - startMs) / 1000L).coerceAtLeast(0L)
        if (points.size < 2 || distanceM < MIN_JOURNEY_M) {
            clearBuffers()
            return null
        }

        val movingSec = (movingMs / 1000L).coerceIn(0L, durationSec).takeIf { it > 0L } ?: durationSec
        val avgSpeed = if (movingSec > 0L) distanceM / movingSec else 0.0
        val effectiveMax = maxOf(maxSpeedMps, avgSpeed)
        val first = points.first()
        val last = points.last()
        val sid = newSid()
        val resolvedTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: JourneyMapMath.defaultTitle(startMs)
        val gain = if (altitudeFixCount >= 2) elevationGainM else null

        val result = JourneyMap(
            sid = sid,
            title = resolvedTitle,
            startMs = startMs,
            endMs = endMs,
            distanceMeters = distanceM,
            durationSec = durationSec,
            movingDurationSec = movingSec,
            avgSpeedMps = avgSpeed,
            maxSpeedMps = effectiveMax,
            elevationGainM = gain,
            trackPolyline = PolylineCodec.encode(points),
            samplesJson = JourneySamplesCodec.encode(samples),
            startLat = first.lat,
            startLng = first.lng,
            endLat = last.lat,
            endLng = last.lng,
            imageFileName = "$sid.png",
            style = style,
            routeColorArgb = routeColorArgb,
            pointCount = points.size,
        )
        clearBuffers()
        return result
    }

    private fun compactHalf() {
        val keptPoints = ArrayList<GeoPoint>(points.size / 2 + 2)
        val keptSamples = ArrayList<JourneyPointSample>(samples.size / 2 + 2)
        for (i in points.indices) {
            if (i == 0 || i == points.lastIndex || i % 2 == 0) {
                keptPoints.add(points[i])
                keptSamples.add(samples[i])
            }
        }
        points.clear()
        points.addAll(keptPoints)
        samples.clear()
        samples.addAll(keptSamples)
    }

    private fun clearBuffers() {
        points.clear()
        samples.clear()
        lastPoint = null
        lastAcceptedAltM = null
        altitudeFixCount = 0
        elevationGainM = 0.0
        distanceM = 0.0
        movingMs = 0L
        maxSpeedMps = 0.0
    }

    companion object {
        const val MIN_MOVE_M = 5.0
        const val MIN_JOURNEY_M = 20.0
        const val ACC_GATE_M = 25f
        private const val STILL_SPEED_MPS = 0.5
        private const val MAX_MOVING_GAP_MS = 15_000L
        private const val MAX_PLAUSIBLE_SPEED_MPS = 120.0
        private const val MIN_ELEV_DELTA_M = 2.0
        private const val MAX_POINTS = 10_000
    }
}
