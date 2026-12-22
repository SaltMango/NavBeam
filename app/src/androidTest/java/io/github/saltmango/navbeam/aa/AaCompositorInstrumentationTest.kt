package io.github.saltmango.navbeam.aa

import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.saltmango.navbeam.dash.video.DashEncoder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AaCompositorInstrumentationTest {

    @Test
    fun compositorDrawsNonBlackToBothEncoderAndPreviewSimultaneously() {
        val logs = mutableListOf<String>()
        val outW = 528
        val outH = 304
        val compositor = AaGlCompositor { msg -> logs += msg }
        assertTrue("Compositor failed to start: $logs", compositor.start(800, 480, outW, outH))

        val encodedCount = AtomicInteger(0)
        val firstKeyLatch = CountDownLatch(1)
        val encoder = DashEncoder(
            onEncodedData = { _, _ -> },
            forceSoftware = false,
            width = outW,
            height = outH,
            fps = 6,
            initialBitrate = 200_000,
            h264Level = "4.1",
            onEncodedDataWithPts = { data, isKey, _ ->
                if (data.isNotEmpty()) {
                    encodedCount.incrementAndGet()
                    if (isKey) firstKeyLatch.countDown()
                }
            },
        )
        encoder.prepare()
        val encSurface = checkNotNull(encoder.inputSurfaceOrNull())

        val readerThread = HandlerThread("preview-reader").apply { start() }
        val reader = ImageReader.newInstance(800, 480, PixelFormat.RGBA_8888, 3)
        val nonBlackPreviewLatch = CountDownLatch(1)
        val centerPixel = IntArray(4)
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val rowStride = plane.rowStride
                val pxStride = plane.pixelStride
                val offset = (240 * rowStride) + (400 * pxStride)
                val red = buf.get(offset).toInt() and 0xFF
                val green = buf.get(offset + 1).toInt() and 0xFF
                val blue = buf.get(offset + 2).toInt() and 0xFF
                centerPixel[0] = red
                centerPixel[1] = green
                centerPixel[2] = blue
                if (green > 150 && red < 80) {
                    nonBlackPreviewLatch.countDown()
                }
            } finally {
                img.close()
            }
        }, Handler(readerThread.looper))

        try {
            compositor.setPace(100L, 200L)
            assertTrue(
                "setMapping failed",
                compositor.setMapping(DashFrameFit.wholeVisible(RectPx(0, 0, 800, 480), 526, 300)),
            )
            compositor.setPreview(reader.surface, 800, 480)
            compositor.setOutput(encSurface, outW, outH)

            val inputSurface = checkNotNull(compositor.inputSurface)
            repeat(8) {
                val canvas = inputSurface.lockCanvas(null)
                canvas.drawColor(Color.rgb(0, 220, 40))
                inputSurface.unlockCanvasAndPost(canvas)
                Thread.sleep(60)
            }

            assertTrue(
                "Expected H.264 keyframe from DashEncoder(${outW}x${outH}), logs=$logs, count=${encodedCount.get()}",
                firstKeyLatch.await(5, TimeUnit.SECONDS),
            )
            assertTrue(
                "Expected non-black green center pixel on preview, got RGB=${centerPixel.take(3)}, logs=$logs",
                nonBlackPreviewLatch.await(5, TimeUnit.SECONDS),
            )
        } finally {
            compositor.clearOutput { encoder.release() }
            compositor.clearPreview()
            compositor.release()
            reader.close()
            readerThread.quitSafely()
        }
    }
}
