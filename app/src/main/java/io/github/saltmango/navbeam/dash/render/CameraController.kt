package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource

data class CameraPosition(
    val center: GeoPoint,
    val heading: Float,
    val zoom: Int,
    val panX: Float,
    val panY: Float,
    val followMode: Boolean
)

data class CameraTarget(
    val raw: NavigationLocation?,
    val matchedLat: Double?,
    val matchedLng: Double?,
    val nextTurnDistanceM: Double? = null
)

interface CameraController {
    fun getPosition(): CameraPosition
    fun isHeadingUp(): Boolean

    fun update(target: CameraTarget): CameraPosition

    fun zoomIn()
    fun zoomOut()
    fun panBy(dx: Float, dy: Float)
    fun recenter()
    fun setPanOffset(x: Float, y: Float)
    fun getPanOffset(): Pair<Float, Float>
    fun setBaseZoom(zoom: Int)
    fun getBaseZoom(): Int
    fun setHeadingUp(headingUp: Boolean)
    fun reset()
}

class DefaultCameraController(
    private val timeSource: TimeSource
) : CameraController {

    companion object {
        internal const val SMOOTH_TAU = 0.12
        private const val MANUAL_IDLE_MS = 8000L
        internal const val DISPLAY_LEAD_S = 0.35
        private const val MAX_PREDICT_S = 3.0
        private const val BEARING_MIN_SPEED = 2.0f
    }

    private var zoom = 16
    private var baseZoom = 16
    private var headingUp = true
    private var panOffsetX = 0f
    private var panOffsetY = 0f
    private var manualPanX = 0f
    private var manualPanY = 0f
    private var followMode = true

    private var camLat = 0.0
    private var camLng = 0.0
    private var camHdg = 0f
    private var camInit = false

    private var lastUpdateMs = 0L

    private var fixLat = 0.0
    private var fixLng = 0.0
    private var fixBearing = 0f
    private var fixSpeed = 0f
    private var fixWallNanos = 0L
    private var lastFixTime = 0L
    private var gpsFixIntervalMs = 0.0
    private var heldRider: GeoPoint? = null
    private var lastManualPanAt = 0L

    private var cachedPosition = CameraPosition(GeoPoint(0.0, 0.0), 0f, 16, 0f, 0f, true)

    override fun getPosition(): CameraPosition = cachedPosition

    override fun isHeadingUp(): Boolean = headingUp

    override fun update(target: CameraTarget): CameraPosition {
        val nowMs = timeSource.wallTimeMs()
        val nowMonoNanos = timeSource.monotonicNanos()

        val dt = if (lastUpdateMs == 0L) {
            0.042
        } else {
            ((nowMs - lastUpdateMs) / 1000.0).coerceIn(0.0, 0.5)
        }
        lastUpdateMs = nowMs

        if (!followMode && nowMs - lastManualPanAt > MANUAL_IDLE_MS) {
            manualPanX = 0f
            manualPanY = 0f
            followMode = true
        }

        val loc = target.raw
        val matchedLat = target.matchedLat
        val matchedLng = target.matchedLng

        val heading = when {
            loc != null && loc.speedMps >= BEARING_MIN_SPEED -> loc.bearing
            camInit -> camHdg
            else -> 0f
        }

        if (loc != null && loc.timeMs != lastFixTime) {
            lastFixTime = loc.timeMs
            if (fixWallNanos > 0L) {
                val gap = (nowMonoNanos - fixWallNanos) / 1_000_000.0
                gpsFixIntervalMs = if (gpsFixIntervalMs <= 0.0) gap else gpsFixIntervalMs + (gap - gpsFixIntervalMs) * 0.3
            }
            fixLat = loc.latitude
            fixLng = loc.longitude
            fixBearing = loc.bearing
            fixSpeed = loc.speedMps
            fixWallNanos = nowMonoNanos
        }

        val acc = loc?.accuracy ?: 12f
        val tau = when {
            acc > 30f -> SMOOTH_TAU * 2.0
            acc > 15f -> SMOOTH_TAU * 1.5
            else      -> SMOOTH_TAU
        }

        val rider: GeoPoint? = when {
            loc == null -> null
            fixSpeed > 0.5f -> {
                val elapsed = if (loc.elapsedRealtimeNanos > 0L) {
                    ((nowMonoNanos - loc.elapsedRealtimeNanos) / 1_000_000_000.0).coerceAtLeast(0.0)
                } else {
                    0.0
                }
                // Keep a 0.25 prediction floor under moderate accuracy degradation and add tau
                // so the EMA filter's steady-state ramp lag does not cancel out display lead.
                val conf = ((60f - loc.accuracy) / 30f).toDouble().coerceIn(0.25, 1.0)
                val dist = predictedDistance(fixSpeed, elapsed + tau + DISPLAY_LEAD_S) * conf
                heldRider = GeoPoint(fixLat, fixLng)
                val proj = project(fixLat, fixLng, fixBearing.toDouble(), dist)
                GeoPoint(proj.first, proj.second)
            }
            else -> {
                val cand = if (matchedLat != null && matchedLng != null) {
                    GeoPoint(matchedLat, matchedLng)
                } else {
                    GeoPoint(loc.latitude, loc.longitude)
                }
                val h = heldRider
                val band = loc.accuracy.coerceIn(8f, 30f).toDouble()
                if (h == null || GeoPoint.distMeters(h, cand) > band) {
                    heldRider = cand
                    cand
                } else {
                    h
                }
            }
        }

        val haveTarget = rider != null
        val targetLat = rider?.lat ?: camLat
        val targetLng = rider?.lng ?: camLng

        val a = if (camInit) (1.0 - Math.exp(-dt / tau)) else 1.0

        if (haveTarget) {
            if (!camInit) {
                camLat = targetLat
                camLng = targetLng
                camHdg = heading
                camInit = true
            } else {
                camLat += (targetLat - camLat) * a
                camLng += (targetLng - camLng) * a
                val dh = (((heading - camHdg) % 360f) + 540f) % 360f - 180f
                camHdg += dh * a.toFloat()
            }
        }

        val centerLat = if (haveTarget) camLat else 0.0
        val centerLng = if (haveTarget) camLng else 0.0
        val camHeading = if (haveTarget) camHdg else heading

        val dist = target.nextTurnDistanceM
        val targetZoom = if (followMode && dist != null) {
            when {
                dist <= 100.0 -> (baseZoom + 2).coerceIn(11, 20)
                dist <= 300.0 -> (baseZoom + 1).coerceIn(11, 20)
                else -> baseZoom
            }
        } else {
            baseZoom
        }
        zoom = targetZoom

        cachedPosition = CameraPosition(
            center = GeoPoint(centerLat, centerLng),
            heading = camHeading,
            zoom = zoom,
            panX = panOffsetX + manualPanX,
            panY = panOffsetY + manualPanY,
            followMode = followMode
        )
        return cachedPosition
    }

    override fun zoomIn() {
        val clamped = (baseZoom + 1).coerceIn(11, 20)
        if (clamped != baseZoom) {
            manualPanX *= 2f
            manualPanY *= 2f
            baseZoom = clamped
            zoom = clamped
            lastManualPanAt = timeSource.wallTimeMs()
            updateCachedPosition()
        }
    }

    override fun zoomOut() {
        val clamped = (baseZoom - 1).coerceIn(11, 20)
        if (clamped != baseZoom) {
            manualPanX /= 2f
            manualPanY /= 2f
            baseZoom = clamped
            zoom = clamped
            lastManualPanAt = timeSource.wallTimeMs()
            updateCachedPosition()
        }
    }

    override fun panBy(dx: Float, dy: Float) {
        manualPanX += dx
        manualPanY += dy
        followMode = false
        lastManualPanAt = timeSource.wallTimeMs()
        updateCachedPosition()
    }

    override fun recenter() {
        manualPanX = 0f
        manualPanY = 0f
        followMode = true
        updateCachedPosition()
    }

    override fun setPanOffset(x: Float, y: Float) {
        panOffsetX = if (x.isFinite()) x else 0f
        panOffsetY = if (y.isFinite()) y else 0f
        updateCachedPosition()
    }

    override fun getPanOffset(): Pair<Float, Float> = panOffsetX to panOffsetY

    override fun setBaseZoom(zoom: Int) {
        val clamped = zoom.coerceIn(11, 20)
        baseZoom = clamped
        this.zoom = clamped
        updateCachedPosition()
    }

    override fun getBaseZoom(): Int = baseZoom

    private fun updateCachedPosition() {
        cachedPosition = CameraPosition(
            center = GeoPoint(camLat, camLng),
            heading = camHdg,
            zoom = zoom,
            panX = panOffsetX + manualPanX,
            panY = panOffsetY + manualPanY,
            followMode = followMode
        )
    }

    override fun setHeadingUp(headingUp: Boolean) {
        this.headingUp = headingUp
    }

    override fun reset() {
        // Keep persistent calibration (baseZoom, panOffsetX/Y) intact across trip resets.
        zoom = baseZoom
        headingUp = true
        manualPanX = 0f
        manualPanY = 0f
        followMode = true
        camLat = 0.0
        camLng = 0.0
        camHdg = 0f
        camInit = false
        lastUpdateMs = 0L
        fixLat = 0.0
        fixLng = 0.0
        fixBearing = 0f
        fixSpeed = 0f
        fixWallNanos = 0L
        lastFixTime = 0L
        gpsFixIntervalMs = 0.0
        heldRider = null
        lastManualPanAt = 0L
        cachedPosition = CameraPosition(
            GeoPoint(0.0, 0.0),
            0f,
            baseZoom,
            panOffsetX,
            panOffsetY,
            true,
        )
    }

    private fun predictedDistance(speedMps: Float, elapsedSec: Double): Double =
        speedMps.toDouble() * elapsedSec.coerceIn(0.0, MAX_PREDICT_S)

    private fun project(lat: Double, lng: Double, bearingDeg: Double, distM: Double): Pair<Double, Double> {
        val r = 6371000.0
        val br = Math.toRadians(bearingDeg)
        val dr = distM / r
        val lat1 = Math.toRadians(lat)
        val lng1 = Math.toRadians(lng)
        val lat2 = Math.asin(Math.sin(lat1) * Math.cos(dr) + Math.cos(lat1) * Math.sin(dr) * Math.cos(br))
        val lng2 = lng1 + Math.atan2(
            Math.sin(br) * Math.sin(dr) * Math.cos(lat1),
            Math.cos(dr) - Math.sin(lat1) * Math.sin(lat2),
        )
        return Math.toDegrees(lat2) to Math.toDegrees(lng2)
    }
}
