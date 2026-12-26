package io.github.saltmango.navbeam.maps

import io.github.saltmango.navbeam.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class JourneyMapModelsTest {

    @Test
    fun samplesCodec_roundTripsAndSanitizesOutOfRangeValues() {
        val input = listOf(
            JourneyPointSample(speedMps = 12.345f, altitudeM = 912.44, timeOffsetSec = 0L),
            JourneyPointSample(speedMps = -3f, altitudeM = null, timeOffsetSec = 10L),
            JourneyPointSample(speedMps = Float.NaN, altitudeM = 50_000.0, timeOffsetSec = 25L),
        )
        val encoded = JourneySamplesCodec.encode(input)
        val decoded = JourneySamplesCodec.decode(encoded)

        assertEquals(3, decoded.size)
        assertEquals(12.35f, decoded[0].speedMps, 0.02f)
        assertEquals(912.4, decoded[0].altitudeM!!, 0.2)
        assertEquals(0L, decoded[0].timeOffsetSec)

        assertEquals(0f, decoded[1].speedMps, 0.001f)
        assertNull(decoded[1].altitudeM)
        assertEquals(10L, decoded[1].timeOffsetSec)

        assertEquals(0f, decoded[2].speedMps, 0.001f)
        assertNull(decoded[2].altitudeM)
        assertEquals(25L, decoded[2].timeOffsetSec)

        assertTrue(JourneySamplesCodec.decode("not valid json").isEmpty())
        assertTrue(JourneySamplesCodec.decode("").isEmpty())
    }

    @Test
    fun fitViewport_keepsRoutePointsInsidePaddedArea() {
        val pts = listOf(
            GeoPoint(12.96, 77.58),
            GeoPoint(12.99, 77.62),
            GeoPoint(12.97, 77.64),
        )
        val vp = JourneyMapMath.fitViewport(
            points = pts,
            widthPx = 1080f,
            heightPx = 930f,
            padLeftPx = 110f,
            padRightPx = 110f,
            padTopPx = 225f,
            padBottomPx = 140f,
            integerScale = false,
        )
        pts.forEach { p ->
            val (x, y) = vp.project(p.lat, p.lng)
            assertTrue("x=$x should stay inside horizontal margins", x in 105f..975f)
            assertTrue("y=$y should stay inside vertical margins", y in 220f..795f)
        }

        val intVp = JourneyMapMath.fitViewport(
            points = pts,
            widthPx = 1080f,
            heightPx = 930f,
            integerScale = true,
        )
        assertEquals(1.0, intVp.worldScaleFactor, 1e-9)
        val range = JourneyMapMath.visibleTileRange(intVp)
        assertTrue(range[1] >= range[0])
        assertTrue(range[3] >= range[2])
    }

    @Test
    fun computeScaleBar_formatsMetricAndImperialUnits() {
        val metric = JourneyMapMath.computeScaleBar(metersPerPixel = 10.0, targetWidthPx = 140f, units = "Kilometres")
        assertNotNull(metric)
        assertEquals("1 km", metric!!.label)
        assertTrue(metric.widthPx in 48f..260f)

        val imperial = JourneyMapMath.computeScaleBar(metersPerPixel = 15.0, targetWidthPx = 140f, units = "Miles")
        assertNotNull(imperial)
        assertTrue(imperial!!.label.endsWith("mi") || imperial.label.endsWith("ft"))

        assertNull(JourneyMapMath.computeScaleBar(metersPerPixel = 0.0))
    }

    @Test
    fun defaultTitle_mapsHoursToFriendlyLabels() {
        fun msAtHour(hour: Int): Long = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 26, hour, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals("Morning Journey", JourneyMapMath.defaultTitle(msAtHour(7)))
        assertEquals("Afternoon Journey", JourneyMapMath.defaultTitle(msAtHour(14)))
        assertEquals("Evening Journey", JourneyMapMath.defaultTitle(msAtHour(18)))
        assertEquals("Night Journey", JourneyMapMath.defaultTitle(msAtHour(23)))
    }

    @Test
    fun formatters_andFileSafetyHelpers_handleEdgeCases() {
        assertEquals("12.35" to "km", JourneyMapMath.formatDistance(12_345.0, "Kilometres"))
        assertEquals("7.67" to "mi", JourneyMapMath.formatDistance(12_345.0, "Miles"))
        assertEquals("150" to "km", JourneyMapMath.formatDistance(150_400.0, "Kilometres"))
        assertEquals("36 km/h", JourneyMapMath.formatSpeed(10.0, "Kilometres"))
        assertEquals("22 mph", JourneyMapMath.formatSpeed(10.0, "Miles"))
        assertEquals("+250 m", JourneyMapMath.formatElevation(250.2, "Kilometres"))
        assertEquals("+820 ft", JourneyMapMath.formatElevation(250.0, "Miles"))
        assertEquals("1h 5m", JourneyMapMath.formatDuration(3900))
        assertEquals("4m 05s", JourneyMapMath.formatDuration(245))
        assertEquals("19s", JourneyMapMath.formatDuration(19))

        assertEquals("Morning-Loop-2026", JourneyMapMath.sanitizeFileStem("  Morning / Loop: 2026!! "))
        assertEquals("navbeam-journey", JourneyMapMath.sanitizeFileStem("///"))

        assertTrue(JourneyMapMath.isSafeImageFileName("abc-123.png"))
        assertFalse(JourneyMapMath.isSafeImageFileName("../secret.png"))
        assertFalse(JourneyMapMath.isSafeImageFileName("sub/file.png"))
        assertFalse(JourneyMapMath.isSafeImageFileName("image.jpg"))
        assertFalse(JourneyMapMath.isSafeImageFileName(""))

        val slowDark = JourneyMapMath.speedGradientColor(-0.5f, JourneyMapStyle.DARK)
        val fastDark = JourneyMapMath.speedGradientColor(1.5f, JourneyMapStyle.DARK)
        assertEquals(0xFF22D3EE.toInt(), slowDark)
        assertEquals(0xFFFF6B35.toInt(), fastDark)
    }

    @Test
    fun gpxExporter_escapesXmlAndIncludesElevationWhenPresent() {
        val map = JourneyMap(
            sid = "gpx-1",
            title = "Hill & Coast <Run>",
            notes = "Great \"view\"'s!",
            startMs = 1_700_000_000_000L,
            endMs = 1_700_000_060_000L,
            distanceMeters = 500.0,
            durationSec = 60L,
            avgSpeedMps = 8.3,
            maxSpeedMps = 12.0,
            startLocationName = "A & B",
            endLocationName = "C > D",
        )
        val pts = listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9756, 77.5946))
        val samples = listOf(
            JourneyPointSample(speedMps = 8f, altitudeM = 910.2, timeOffsetSec = 0L),
            JourneyPointSample(speedMps = 12f, altitudeM = null, timeOffsetSec = 60L),
        )

        val xml = GpxExporter.toGpx(map, pts, samples)
        assertTrue(xml.contains("<name>Hill &amp; Coast &lt;Run&gt;</name>"))
        assertTrue(xml.contains("A &amp; B to C &gt; D"))
        assertTrue(xml.contains("&quot;view&quot;&apos;s!"))
        assertTrue(xml.contains("<ele>910.2</ele>"))
        assertEquals(1, "<ele>".toRegex().findAll(xml).count())
        assertTrue(xml.contains("""lat="12.971600" lon="77.594600""""))
        assertTrue(xml.contains("""lat="12.975600" lon="77.594600""""))
    }
}
