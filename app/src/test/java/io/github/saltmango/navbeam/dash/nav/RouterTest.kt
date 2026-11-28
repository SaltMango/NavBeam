package io.github.saltmango.navbeam.dash.nav

import io.github.saltmango.navbeam.core.GeoPoint
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class RouterTest {

    // Encodes (12.97160, 77.59460) -> (12.97500, 77.59900)
    private val step1Polyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9730, 77.5965))
    )
    // Shares junction vertex (12.9730, 77.5965) to verify deduplication
    private val step2Polyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9730, 77.5965), GeoPoint(12.9750, 77.5990))
    )
    private val overviewPolyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9750, 77.5990))
    )

    @Test
    fun buildDirectionsUrl_singleStopAndWaypoints() {
        val from = GeoPoint(12.9716, 77.5946)
        val stop1 = GeoPoint(12.9800, 77.6000)
        val dest = GeoPoint(13.0100, 77.6200)

        val singleUrl = Router.buildDirectionsUrl("AIzaSyTestKey", from, listOf(dest))
        assertTrue(singleUrl.startsWith("https://maps.googleapis.com/maps/api/directions/json?"))
        assertTrue(singleUrl.contains("mode=two_wheeler"))
        assertTrue(singleUrl.contains("departure_time=now"))
        assertTrue(singleUrl.contains("traffic_model=best_guess"))
        assertTrue(singleUrl.contains("key=AIzaSyTestKey"))
        assertFalse(singleUrl.contains("waypoints="))

        val multiUrl = Router.buildDirectionsUrl("AIzaSyTestKey", from, listOf(stop1, dest), travelMode = "driving")
        assertTrue(multiUrl.contains("mode=driving"))
        assertTrue(multiUrl.contains("waypoints=12.98%2C77.6"))
        assertTrue(multiUrl.contains("destination=13.01%2C77.62"))
    }

    @Test
    fun parseDirectionsOutcome_parsesStepsTrafficAndHtmlEntities() {
        val json = """
            {
              "status": "OK",
              "routes": [
                {
                  "overview_polyline": { "points": "$overviewPolyline" },
                  "legs": [
                    {
                      "distance": { "value": 640 },
                      "duration": { "value": 90 },
                      "duration_in_traffic": { "value": 125 },
                      "steps": [
                        {
                          "start_location": { "lat": 12.9716, "lng": 77.5946 },
                          "html_instructions": "Head <b>north</b>&nbsp;on 1st &amp; Main",
                          "polyline": { "points": "$step1Polyline" }
                        },
                        {
                          "start_location": { "lat": 12.9730, "lng": 77.5965 },
                          "maneuver": "turn-right",
                          "html_instructions": "Turn <b>right</b> toward &#39;Park&#39;",
                          "polyline": { "points": "$step2Polyline" }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val outcome = Router.parseDirectionsOutcome(json)
        assertTrue(outcome is RouteOutcome.Success)
        val route = (outcome as RouteOutcome.Success).route

        // 2 + 2 vertices with 1 shared vertex deduplicated => 3 vertices
        assertEquals(3, route.geometry.size)
        assertEquals(3, route.cumulative.size)
        assertEquals(640.0, route.totalMeters, 0.01)
        assertEquals(125.0, route.totalSeconds, 0.01)
        assertEquals(90.0, route.staticSeconds, 0.01)

        assertEquals(2, route.maneuvers.size)
        assertEquals(ManeuverType.CONTINUE, route.maneuvers[0].type)
        assertEquals("Head north on 1st & Main", route.maneuvers[0].instruction)
        assertEquals(0.0, route.maneuvers[0].cumulativeMeters, 0.01)

        assertEquals(ManeuverType.TURN_RIGHT, route.maneuvers[1].type)
        assertEquals("Turn right toward 'Park'", route.maneuvers[1].instruction)
        assertEquals("turn-right", route.maneuvers[1].rawGoogleManeuver)
        assertTrue(route.maneuvers[1].cumulativeMeters > 0.0)
    }

    @Test
    fun parseDirectionsOutcome_fallsBackToOverviewPolylineWhenStepPolylinesMissing() {
        val json = """
            {
              "status": "OK",
              "routes": [
                {
                  "overview_polyline": { "points": "$overviewPolyline" },
                  "legs": [
                    {
                      "distance": { "value": 500 },
                      "duration": { "value": 60 },
                      "steps": [
                        {
                          "start_location": { "lat": 12.9716, "lng": 77.5946 },
                          "html_instructions": "Go straight"
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val outcome = Router.parseDirectionsOutcome(json)
        assertTrue(outcome is RouteOutcome.Success)
        val route = (outcome as RouteOutcome.Success).route
        assertEquals(2, route.geometry.size)
        assertEquals(500.0, route.totalMeters, 0.01)
    }

    @Test
    fun parseDirectionsOutcome_mapsApiErrorsAndRedactsLeakedKey() {
        val deniedJson = """
            {
              "status": "REQUEST_DENIED",
              "error_message": "API key AIzaSySecretKeyValue1234567890 is not authorized."
            }
        """.trimIndent()
        val denied = Router.parseDirectionsOutcome(deniedJson)
        assertTrue(denied is RouteOutcome.Failure)
        denied as RouteOutcome.Failure
        assertEquals(RouteError.REQUEST_DENIED, denied.error)
        assertFalse(denied.message.contains("AIzaSySecretKeyValue1234567890"))
        assertTrue(denied.message.contains("[redacted-api-key]"))

        val zero = Router.parseDirectionsOutcome("""{"status":"ZERO_RESULTS","routes":[]}""")
        assertEquals(RouteError.ZERO_RESULTS, (zero as RouteOutcome.Failure).error)

        val quota = Router.parseDirectionsOutcome("""{"status":"OVER_QUERY_LIMIT"}""")
        assertEquals(RouteError.OVER_QUERY_LIMIT, (quota as RouteOutcome.Failure).error)

        val invalid = Router.parseDirectionsOutcome("""{"status":"INVALID_REQUEST"}""")
        assertEquals(RouteError.INVALID_REQUEST, (invalid as RouteOutcome.Failure).error)

        val malformed = Router.parseDirectionsOutcome("{not-json")
        assertEquals(RouteError.PARSE_ERROR, (malformed as RouteOutcome.Failure).error)
    }

    @Test
    fun buildRoutesBodyAndParseRoutesOutcome_roundTrip() {
        val body = JSONObject(
            Router.buildRoutesBody(
                GeoPoint(12.9716, 77.5946),
                listOf(GeoPoint(12.98, 77.60), GeoPoint(13.01, 77.62)),
            )
        )
        assertEquals("TWO_WHEELER", body.getString("travelMode"))
        assertEquals("TRAFFIC_AWARE", body.getString("routingPreference"))
        assertEquals(1, body.getJSONArray("intermediates").length())

        val routesJson = """
            {
              "routes": [
                {
                  "polyline": { "encodedPolyline": "$overviewPolyline" },
                  "legs": [
                    {
                      "distanceMeters": 720,
                      "duration": { "seconds": "140" },
                      "staticDuration": { "seconds": "110" },
                      "steps": [
                        {
                          "startLocation": { "latLng": { "latitude": 12.9716, "longitude": 77.5946 } },
                          "navigationInstruction": {
                            "maneuver": "TURN_LEFT",
                            "instructions": "Turn left onto MG Road"
                          }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val outcome = Router.parseRoutesOutcome(routesJson)
        assertTrue(outcome is RouteOutcome.Success)
        val route = (outcome as RouteOutcome.Success).route
        assertEquals(720.0, route.totalMeters, 0.01)
        assertEquals(140.0, route.totalSeconds, 0.01)
        assertEquals(110.0, route.staticSeconds, 0.01)
        assertEquals(1, route.maneuvers.size)
        assertEquals(ManeuverType.TURN_LEFT, route.maneuvers[0].type)
        assertEquals("TURN_LEFT", route.maneuvers[0].rawGoogleManeuver)
    }

    @Test
    fun parseRoutesOutcome_mapsErrorCodes() {
        val errJson = """
            {
              "error": {
                "code": 403,
                "status": "PERMISSION_DENIED",
                "message": "Routes API has not been used in project before."
              }
            }
        """.trimIndent()
        val outcome = Router.parseRoutesOutcome(errJson)
        assertTrue(outcome is RouteOutcome.Failure)
        assertEquals(RouteError.REQUEST_DENIED, (outcome as RouteOutcome.Failure).error)

        val empty = Router.parseRoutesOutcome("""{"routes":[]}""")
        assertEquals(RouteError.ZERO_RESULTS, (empty as RouteOutcome.Failure).error)
    }

    @Test(expected = SecurityException::class)
    fun readBoundedUtf8_rejectsOversizedPayloads() {
        val stream = ByteArrayInputStream(ByteArray(128))
        Router.readBoundedUtf8(stream, maxBytes = 64)
    }
}
