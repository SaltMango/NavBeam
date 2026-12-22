package io.github.saltmango.navbeam.system.osm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.Keep
import androidx.core.graphics.createBitmap
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.map.DashMapFrame
import kotlin.math.max

internal data class VectorFrame(
    val content: MapContent,
    val lat: Double, val lng: Double, val zoom: Int, val bearing: Float, val pitch: Float,
    val panX: Float, val panY: Float,
    val riderLat: Double?, val riderLng: Double?, val destLat: Double?, val destLng: Double?,
) {
    constructor(frame: DashMapFrame, content: MapContent) : this(
        content, frame.centerLat, frame.centerLng, frame.zoom,
        if (frame.headingUp) frame.heading else 0f, if (frame.tilt3d) 43f else 0f,
        frame.panX, frame.panY, frame.riderLat, frame.riderLng, frame.destLat, frame.destLng,
    )
}

internal data class MarkerPositions(val rider: FloatArray?, val destination: FloatArray?, val bearing: Float)

/** One render can be in flight. New camera requests replace the pending request. */
internal interface VectorSession : AutoCloseable {
    fun request(frame: VectorFrame)
    fun requestAndWait(frame: VectorFrame, timeoutMs: Long) {
        request(frame)
    }
    fun present(canvas: Canvas): MarkerPositions?
}

@Keep
internal class NativeMapSession(
    private val width: Int,
    private val height: Int,
    private val styles: OsmStyles,
    private val invalidate: () -> Unit,
) : VectorSession {
    private val thread = HandlerThread("OSM offscreen").apply { start() }
    private val owner = Handler(thread.looper)
    private val lock = Object()
    private var wanted: VectorFrame? = null
    private var lastAttemptedFrame: VectorFrame? = null
    private var scheduled = false
    private var closed = false
    private var front: Bitmap? = null
    private var positions: MarkerPositions? = null
    private var displayed: MapContent? = null

    // Only the owner looper touches the peer, the in-flight request and the back buffer.
    private var peer = 0L
    private var rendering: VectorFrame? = null
    private var loaded: MapContent? = null
    private var back: Bitmap? = null

    override fun request(frame: VectorFrame) = synchronized(lock) {
        if (closed || wanted == frame) return
        wanted = frame
        if (!scheduled) {
            scheduled = true
            owner.post(::renderLatest)
        }
        Unit
    }

    override fun requestAndWait(frame: VectorFrame, timeoutMs: Long) {
        synchronized(lock) {
            if (closed) return
            if (lastAttemptedFrame == frame && front != null) return
            if (wanted != frame) {
                wanted = frame
                if (!scheduled) {
                    scheduled = true
                    owner.post(::renderLatest)
                }
            }
            val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
            while (!closed && lastAttemptedFrame != frame) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) break
                val waitMs = remainingNs / 1_000_000L
                val waitNanos = (remainingNs % 1_000_000L).toInt()
                try {
                    lock.wait(waitMs, waitNanos)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
    }

    private fun renderLatest() {
        val next = synchronized(lock) { if (closed) null else wanted } ?: return
        rendering = next
        try {
            ensureNativeLoaded()
            if (peer == 0L) peer = open(width, height)
            val prevLoaded = loaded
            val fullStyleNeeded = prevLoaded == null ||
                prevLoaded.style != next.content.style ||
                prevLoaded.theme != next.content.theme ||
                prevLoaded.archives != next.content.archives ||
                prevLoaded.color != next.content.color ||
                prevLoaded.width != next.content.width
            val json = if (fullStyleNeeded) styles.build(next.content) else null
            val routeJson = if (!fullStyleNeeded && prevLoaded.route != next.content.route) {
                styles.routeGeoJson(next.content.route)
            } else {
                null
            }
            render(peer, json, routeJson, doubleArrayOf(next.lat, next.lng, max(0, next.zoom - 1).toDouble(),
                next.bearing.toDouble(), next.pitch.toDouble(), next.panX.toDouble(), next.panY.toDouble()))
        } catch (error: RuntimeException) {
            AppLog.e("MapLibreDash", "Could not start offline frame", error)
            onNativeResult(false)
        }
    }

    private fun position(lat: Double?, lng: Double?): FloatArray? =
        if (lat == null || lng == null) null else FloatArray(2).also { project(peer, lat, lng, it) }

    @Keep
    private fun onNativeResult(success: Boolean) {
        val frame = rendering ?: return
        try {
            if (success) {
                val bitmap = back ?: createBitmap(width, height).also { back = it }
                readPixels(peer, bitmap)
                val markers = MarkerPositions(position(frame.riderLat, frame.riderLng),
                    position(frame.destLat, frame.destLng), frame.bearing)
                loaded = frame.content
                synchronized(lock) {
                    if (!closed) {
                        back = front
                        front = bitmap
                        positions = markers
                        displayed = frame.content
                        lastAttemptedFrame = frame
                        invalidate()
                    }
                    lock.notifyAll()
                }
            } else {
                loaded = null
                AppLog.w("MapLibreDash", "Offline map frame could not be rendered")
                synchronized(lock) {
                    lastAttemptedFrame = frame
                    lock.notifyAll()
                }
            }
        } catch (error: RuntimeException) {
            loaded = null
            AppLog.e("MapLibreDash", "Could not copy offline frame", error)
            synchronized(lock) {
                lastAttemptedFrame = frame
                lock.notifyAll()
            }
        } finally {
            rendering = null
            synchronized(lock) {
                if (!closed && frame != wanted) owner.post(::renderLatest) else scheduled = false
            }
        }
    }

    companion object {
        @Volatile
        private var nativeLoaded = false

        private fun ensureNativeLoaded() {
            if (nativeLoaded) return
            synchronized(NativeMapSession::class.java) {
                if (!nativeLoaded) {
                    System.loadLibrary("navbeam_maplibre")
                    nativeLoaded = true
                }
            }
        }
    }

    override fun present(canvas: Canvas): MarkerPositions? = synchronized(lock) {
        val target = wanted?.content
        if (displayed?.style != target?.style ||
            displayed?.theme != target?.theme ||
            displayed?.archives != target?.archives
        ) return null
        front?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        positions
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
        owner.post {
            try {
                if (peer != 0L) closeNative(peer)
                peer = 0
                back?.recycle()
                synchronized(lock) { front?.recycle(); front = null }
            } finally {
                thread.quit()
            }
        }
        var interrupted = false
        while (thread.isAlive) {
            try {
                thread.join()
            } catch (_: InterruptedException) {
                // Complete cleanup before honoring the interrupt.
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private external fun open(width: Int, height: Int): Long
    private external fun render(peer: Long, style: String?, routeGeoJson: String?, camera: DoubleArray)
    private external fun readPixels(peer: Long, bitmap: Bitmap)
    private external fun project(peer: Long, lat: Double, lng: Double, xy: FloatArray)
    private external fun closeNative(peer: Long)
}
