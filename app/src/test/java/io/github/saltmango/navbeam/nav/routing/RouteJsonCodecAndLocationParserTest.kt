package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteJsonCodecAndLocationParserTest {

    @Test
    fun routeJsonCodec_roundTripValidRoute() {
        val p1 = GeoPoint(12.9716, 77.5946)
        val p2 = GeoPoint(12.9750, 77.5990)
        val route = Route(
            geometry = listOf(p1, p2),
            maneuvers = listOf(
                Maneuver(ManeuverType.DEPART, "Head north", p1, 0.0),
                Maneuver(ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE, "Take exit 3 at the roundabout", p1, 250.0, roundaboutExit = 3),
                Maneuver(ManeuverType.ARRIVE, "Arrive", p2, 600.0),
            ),
            totalMeters = 600.0,
            totalSeconds = 120.0,
            staticSeconds = 100.0,
            cumulative = doubleArrayOf(0.0, GeoPoint.distMeters(p1, p2)),
        )

        val json = RouteJsonCodec.toJson(route)
        val parsed = RouteJsonCodec.fromJson(json)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.geometry.size)
        assertEquals(3, parsed.maneuvers.size)
        assertEquals(ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE, parsed.maneuvers[1].type)
        assertEquals(3, parsed.maneuvers[1].roundaboutExit)
        assertEquals(600.0, parsed.totalMeters, 0.01)
    }

    @Test
    fun routeJsonCodec_rejectsNonFiniteAndOutOfBoundsCoordinates() {
        val nanGeom = """
            {
              "totalMeters": 100.0,
              "totalSeconds": 10.0,
              "geometry": [
                {"lat": 12.97, "lng": 77.59},
                {"lat": "NaN", "lng": 77.60}
              ],
              "maneuvers": []
            }
        """.trimIndent()
        assertNull(RouteJsonCodec.fromJson(nanGeom))

        val outOfRangeLat = """
            {
              "totalMeters": 100.0,
              "totalSeconds": 10.0,
              "geometry": [
                {"lat": 95.0, "lng": 77.59},
                {"lat": 12.98, "lng": 77.60}
              ],
              "maneuvers": []
            }
        """.trimIndent()
        assertNull(RouteJsonCodec.fromJson(outOfRangeLat))

        val outOfRangeLng = """
            {
              "totalMeters": 100.0,
              "totalSeconds": 10.0,
              "geometry": [
                {"lat": 12.97, "lng": 77.59},
                {"lat": 12.98, "lng": -181.5}
              ],
              "maneuvers": []
            }
        """.trimIndent()
        assertNull(RouteJsonCodec.fromJson(outOfRangeLng))

        val negativeTotal = """
            {
              "totalMeters": -5.0,
              "totalSeconds": 10.0,
              "geometry": [
                {"lat": 12.97, "lng": 77.59},
                {"lat": 12.98, "lng": 77.60}
              ],
              "maneuvers": []
            }
        """.trimIndent()
        assertNull(RouteJsonCodec.fromJson(negativeTotal))
    }

    @Test
    fun locationParser_extractsValidCoordsAndBoundsOversizedInput() {
        assertEquals(
            12.9716 to 77.5946,
            LocationParser.extractCoords("https://www.google.com/maps/place/@12.9716,77.5946,15z"),
        )
        assertEquals(
            -33.8688 to 151.2093,
            LocationParser.extractCoords("geo:-33.8688,151.2093?q=Sydney"),
        )
        assertEquals(
            11.88897 to 75.36100,
            LocationParser.extractCoords("https://www.google.com/maps/search/?api=1&query=11.88897%2C75.36100"),
        )
        assertEquals(
            11.9812 to 75.3823,
            LocationParser.extractCoords("https://www.google.com/maps/place/Club+46/data=%213m1%214b1%218m2%213d11.9812%214d75.3823"),
        )
        assertEquals(
            12.2958 to 76.6394,
            LocationParser.extractCoords("google.navigation:q=12.2958,76.6394"),
        )
        assertNull(LocationParser.extractCoords("@91.5000,77.5946"))

        val pad = "a".repeat(LocationParser.MAX_INPUT_CHARS + 50)
        assertNull(LocationParser.extractCoords("$pad@12.9716,77.5946"))
    }

    @Test
    fun sharedLocationParser_extractsShareUrlAndMeaningfulLabels() {
        val shareText = "Club 46 Pitstop\nhttps://maps.app.goo.gl/AbCdEf123456"
        assertEquals("https://maps.app.goo.gl/AbCdEf123456", SharedLocationParser.extractShareUrl(shareText))
        assertEquals("Club 46 Pitstop", SharedLocationParser.extractLabel(shareText))

        assertEquals(
            "Cafe Spot",
            SharedLocationParser.extractLabel("geo:11.88,75.36?q=11.88,75.36(Cafe+Spot)"),
        )
        assertEquals(
            "Thalassery Fort",
            SharedLocationParser.extractLabel(
                text = "https://maps.app.goo.gl/xyz",
                resolvedUrl = "https://www.google.com/maps/place/Thalassery+Fort/@11.7480,75.4890,17z",
            ),
        )
        assertNull(SharedLocationParser.extractLabel("Dropped pin\nhttps://maps.app.goo.gl/xyz"))
        assertNull(SharedLocationParser.extractLabel("11.88897, 75.36100\nhttps://maps.app.goo.gl/xyz"))
    }

    @Test
    fun linkResolver_allowlistsGoogleMapsShortUrlsAndTargetsOnly() {
        assertTrue(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("https://maps.app.goo.gl/AbCdEf"))
        assertTrue(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("https://goo.gl/maps/AbCdEf"))
        assertTrue(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("https://g.co/maps/AbCdEf"))
        assertFalse(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("https://goo.gl/other"))
        assertFalse(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("https://evil.example/maps"))
        assertFalse(HttpGoogleMapsLinkResolver.isExpandableMapsShortUrl("file:///etc/passwd"))

        assertTrue(HttpGoogleMapsLinkResolver.isAllowedHost("maps.google.co.in"))
        assertTrue(HttpGoogleMapsLinkResolver.isAllowedHost("www.google.com"))
        assertFalse(HttpGoogleMapsLinkResolver.isAllowedHost("www.google.evil.com"))
        assertFalse(HttpGoogleMapsLinkResolver.isAllowedHost("maps.google.evil.com"))
    }
}
