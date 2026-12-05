package io.github.saltmango.navbeam.system.osm

import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.saltmango.navbeam.core.map.DashMapFrame
import io.github.saltmango.navbeam.core.map.DashMapStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HeadlessMapSmokeTest {
    @Test
    fun localVectorRendersWithoutAnActivityAndSwitchesPalette() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = File.createTempFile("headless", ".pmtiles", context.cacheDir)
        val bitmap = createBitmap(480, 480)
        val ready = LinkedBlockingQueue<Unit>()
        try {
            archive.writeBytes(waterArchive())
            OfflineMapValidator.validateMapFile(archive)
            NativeMapSession(480, 480, OsmStyles(context)) { ready.offer(Unit) }.use { session ->
                val frame = DashMapFrame(centerLat = 0.0, centerLng = 0.0, zoom = 1)
                val day = MapContent(DashMapStyle.Day, listOf(archive), emptyList(), null, null)
                session.request(VectorFrame(frame, day))
                assertTrue("Day vector frame timed out", ready.poll(20, TimeUnit.SECONDS) != null)
                session.present(Canvas(bitmap))
                assertEquals(0xff82c9ed.toInt(), bitmap.getPixel(240, 240))
                session.request(VectorFrame(frame, day.copy(style = DashMapStyle.Night)))
                assertTrue("Night vector frame timed out", ready.poll(20, TimeUnit.SECONDS) != null)
                session.present(Canvas(bitmap))
                assertEquals(0xff102d42.toInt(), bitmap.getPixel(240, 240))
            }
        } finally {
            bitmap.recycle()
            archive.delete()
        }
    }

    private fun waterArchive(): ByteArray {
        fun ByteArrayOutputStream.varint(value: Int) {
            var remaining = value
            while (remaining > 127) {
                write((remaining and 127) or 128)
                remaining = remaining ushr 7
            }
            write(remaining)
        }
        fun message(tag: Int, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
            varint(tag)
            varint(data.size)
            write(data)
        }.toByteArray()

        // The only MVT layer contains a clockwise polygon covering the z0 tile.
        val geometry = ByteArrayOutputStream().apply {
            listOf(9, 0, 0, 26, 8192, 0, 0, 8192, 8191, 0, 15).forEach { varint(it) }
        }.toByteArray()
        val feature = byteArrayOf(0x18, 3) + message(0x22, geometry)
        val layer = message(0x0a, "water".toByteArray()) + message(0x12, feature) +
            byteArrayOf(0x28, 0x80.toByte(), 0x20, 0x78, 2)
        val tile = message(0x1a, layer)
        val metadata = """{"vector_layers":[{"id":"water"},{"id":"transportation"},{"id":"transportation_name"},{"id":"place"}]}"""
            .toByteArray()
        return ByteBuffer.allocate(132 + metadata.size + tile.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("PMTiles".toByteArray())
            put(3)
            putLong(127).putLong(5)
            putLong(132).putLong(metadata.size.toLong())
            putLong(0).putLong(0)
            putLong(132L + metadata.size).putLong(tile.size.toLong())
            putLong(1).putLong(1).putLong(1)
            put(97, 1).put(98, 1).put(99, 1)
            putInt(102, -1_800_000_000).putInt(106, -850_000_000)
            putInt(110, 1_800_000_000).putInt(114, 850_000_000)
            position(127)
            put(byteArrayOf(1, 0, 1, tile.size.toByte(), 1))
            put(metadata)
            put(tile)
        }.array()
    }
}
