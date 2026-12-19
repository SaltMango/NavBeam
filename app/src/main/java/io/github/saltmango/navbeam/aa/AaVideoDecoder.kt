package io.github.saltmango.navbeam.aa

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface

/**
 * Lightweight, self-contained H.264 `MediaCodec` decoder rendering Android Auto's video stream
 * directly onto an attached [Surface] (e.g. the `SurfaceView` inside `AndroidAutoPreviewScreen`).
 */
class AaVideoDecoder(
    private val width: Int = AaVideo.WIDTH,
    private val height: Int = AaVideo.HEIGHT,
) {
    private val lock = Any()
    private var codec: MediaCodec? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var configured = false
    private var csdBuffer: ByteArray? = null

    fun setSurface(newSurface: Surface?) {
        synchronized(lock) {
            if (surface === newSurface) return
            stopLocked()
            surface = newSurface
            if (newSurface != null && newSurface.isValid && csdBuffer != null) {
                startLocked(csdBuffer)
            }
        }
    }

    fun decode(data: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        synchronized(lock) {
            val targetSurface = surface
            if (targetSurface == null || !targetSurface.isValid) {
                // Keep SPS/PPS config bytes so when the preview surface attaches we can start immediately.
                if (looksLikeConfig(data, offset, length)) {
                    csdBuffer = data.copyOfRange(offset, offset + length)
                }
                return
            }

            if (!configured) {
                if (looksLikeConfig(data, offset, length)) {
                    csdBuffer = data.copyOfRange(offset, offset + length)
                }
                startLocked(csdBuffer)
            }

            val mc = codec ?: return
            try {
                val inputIndex = mc.dequeueInputBuffer(TIMEOUT_US)
                if (inputIndex >= 0) {
                    val buf = mc.getInputBuffer(inputIndex)
                    if (buf != null) {
                        buf.clear()
                        buf.put(data, offset, length)
                        mc.queueInputBuffer(inputIndex, 0, length, System.nanoTime() / 1_000L, 0)
                    }
                }
                drainOutputLocked(mc)
            } catch (e: Exception) {
                Log.w(TAG, "Decode failed; resetting decoder: ${e.message}")
                stopLocked()
            }
        }
    }

    private fun startLocked(csd: ByteArray?) {
        val targetSurface = surface ?: return
        if (!targetSurface.isValid) return
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (csd != null && csd.isNotEmpty()) {
                format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(csd))
            }
            val mc = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            mc.configure(format, targetSurface, null, 0)
            mc.start()
            codec = mc
            configured = true
            Log.i(TAG, "MediaCodec H.264 decoder started (${width}x${height})")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start MediaCodec decoder", e)
            stopLocked()
        }
    }

    private fun drainOutputLocked(mc: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var outIndex = mc.dequeueOutputBuffer(info, 0)
        while (outIndex >= 0) {
            mc.releaseOutputBuffer(outIndex, true)
            outIndex = mc.dequeueOutputBuffer(info, 0)
        }
    }

    fun release() {
        synchronized(lock) {
            stopLocked()
            surface = null
            csdBuffer = null
        }
    }

    private fun stopLocked() {
        configured = false
        codec?.let { mc ->
            runCatching { mc.stop() }
            runCatching { mc.release() }
        }
        codec = null
    }

    private fun looksLikeConfig(data: ByteArray, offset: Int, length: Int): Boolean {
        if (length < 5) return false
        var i = offset
        val end = offset + minOf(length, 32)
        while (i + 4 < end) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                val nalStart = when {
                    data[i + 2] == 1.toByte() -> i + 3
                    data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> i + 4
                    else -> { i++; continue }
                }
                if (nalStart < offset + length) {
                    val nalType = data[nalStart].toInt() and 0x1F
                    if (nalType == 7 || nalType == 8) return true
                }
            }
            i++
        }
        return false
    }

    companion object {
        private const val TAG = "AaVideoDecoder"
        private const val TIMEOUT_US = 10_000L
    }
}
