package io.github.saltmango.navbeam.dash.video

import android.graphics.Bitmap
import android.graphics.Canvas

/**
 * No-op [FrameStreamer] used exclusively by debug-only Local Dash Preview mode so the real
 * frame pipeline renders off-screen bitmaps into its preview pool without starting MediaCodec,
 * opening UDP sockets, or binding a dash Wi-Fi link.
 */
internal class PreviewOnlyFrameStreamer : FrameStreamer {
    @Volatile private var running = false

    override suspend fun start(config: StreamerConfig) {
        running = true
    }

    override suspend fun submitFrame(bitmap: Bitmap) = Unit

    override suspend fun submitDraw(drawBlock: (Canvas) -> Unit) = Unit

    override fun setFrameDuration(durationMs: Long) = Unit

    override fun stop() {
        running = false
    }

    override fun updateBitrate(bitrate: Int) = Unit

    override fun setFailureListener(listener: StreamFailureListener) = Unit

    override fun getMetrics(): StreamerMetrics = StreamerMetrics(
        encoderTimeSum = 0L,
        encoderTimeCount = 0,
        encoderSkippedCount = 0,
        rtpLatencySum = 0L,
        rtpLatencyCount = 0,
        totalBytesSent = 0L,
        encoderMode = "PREVIEW",
    )

    override fun isRunning(): Boolean = running
}
