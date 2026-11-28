package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolylineCodecTest {

    @Test
    fun encodeAndDecode_roundTripsPositiveAndNegativeCoordinates() {
        val points = listOf(
            GeoPoint(38.5, -120.2),
            GeoPoint(40.7, -120.95),
            GeoPoint(43.252, -126.453),
        )

        val encoded = PolylineCodec.encode(points)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", encoded)

        val decoded = PolylineCodec.decode(encoded)
        assertEquals(points.size, decoded.size)
        points.indices.forEach { i ->
            assertEquals(points[i].lat, decoded[i].lat, 1e-5)
            assertEquals(points[i].lng, decoded[i].lng, 1e-5)
        }
    }

    @Test
    fun decode_handlesEmptyAndTruncatedInputWithoutThrowing() {
        assertTrue(PolylineCodec.decode("").isEmpty())
        val truncated = PolylineCodec.decode("_p~iF")
        assertTrue(truncated.isEmpty())
    }
}
