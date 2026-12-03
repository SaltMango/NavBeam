package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class RouterTest {

    private val step1Polyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9730, 77.5965))
    )
    private val step2Polyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9730, 77.5965), GeoPoint(12.9750, 77.5990))
    )
    private val overviewPolyline = PolylineCodec.encode(
        listOf(GeoPoint(12.9716, 77.5946), GeoPoint(12.9750, 77.5990))
    )

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    @Test
    fun buildDirectionsUrl_singleStopAndWaypoints() {
        val from = GeoPoint(12.9716, 77.5946)
        val stop1 = GeoPoint(12.9800, 77.6000)
        val dest = GeoPoint(13.0100, 77.6200)

        val singleUrl = GoogleDirectionsRouter.buildUrl("AIzaSyTestKey", from, listOf(dest))
        assertTrue(singleUrl.startsWith("https://maps.googleapis.com/maps/api/directions/json?"))
        assertTrue(singleUrl.contains("mode=two_wheeler"))
        assertTrue(singleUrl.contains("departure_time=now"))
        assertTrue(singleUrl.contains("traffic_model=best_guess"))
        assertTrue(singleUrl.contains("key=AIzaSyTestKey"))
        assertFalse(singleUrl.contains("waypoints="))

        val multiUrl = GoogleDirectionsRouter.buildUrl("AIzaSyTestKey", from, listOf(stop1, dest), travelMode = "driving")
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

        val outcome = GoogleDirectionsRouter.parseOutcome(json)
        assertTrue(outcome is RouteOutcome.Success)
        val route = (outcome as RouteOutcome.Success).route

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

        val outcome = GoogleDirectionsRouter.parseOutcome(json)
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
        val denied = GoogleDirectionsRouter.parseOutcome(deniedJson)
        assertTrue(denied is RouteOutcome.Failure)
        denied as RouteOutcome.Failure
        assertEquals(RouteError.REQUEST_DENIED, denied.error)
        assertFalse(denied.message.contains("AIzaSySecretKeyValue1234567890"))
        assertTrue(denied.message.contains("[redacted-api-key]"))

        val zero = GoogleDirectionsRouter.parseOutcome("""{"status":"ZERO_RESULTS","routes":[]}""")
        assertEquals(RouteError.ZERO_RESULTS, (zero as RouteOutcome.Failure).error)

        val quota = GoogleDirectionsRouter.parseOutcome("""{"status":"OVER_QUERY_LIMIT"}""")
        assertEquals(RouteError.OVER_QUERY_LIMIT, (quota as RouteOutcome.Failure).error)

        val invalid = GoogleDirectionsRouter.parseOutcome("""{"status":"INVALID_REQUEST"}""")
        assertEquals(RouteError.INVALID_REQUEST, (invalid as RouteOutcome.Failure).error)

        val malformed = GoogleDirectionsRouter.parseOutcome("{not-json")
        assertEquals(RouteError.PARSE_ERROR, (malformed as RouteOutcome.Failure).error)
    }

    @Test
    fun buildRoutesBodyAndParseRoutesOutcome_roundTrip() {
        val body = JSONObject(
            GoogleRoutesRouter.buildBody(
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

        val outcome = GoogleRoutesRouter.parseOutcome(routesJson)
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
        val outcome = GoogleRoutesRouter.parseOutcome(errJson)
        assertTrue(outcome is RouteOutcome.Failure)
        assertEquals(RouteError.REQUEST_DENIED, (outcome as RouteOutcome.Failure).error)

        val empty = GoogleRoutesRouter.parseOutcome("""{"routes":[]}""")
        assertEquals(RouteError.ZERO_RESULTS, (empty as RouteOutcome.Failure).error)
    }

    @Test
    fun routeRouter_validatesInputsMissingKeysAndDispatchesProvider() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val router = RouteRouter(
            activeModeProvider = { MapProviderMode.DIRECTIONS },
            apiKeyProvider = { mode -> if (mode == MapProviderMode.ROUTES) "routes-key" else "" },
            dispatchers = testDispatchers(dispatcher),
            directionsFetcher = { _, _, _ -> RouteOutcome.Failure(RouteError.ZERO_RESULTS, "none") },
            routesFetcher = { _, from, stops ->
                RouteOutcome.Success(
                    Route(
                        geometry = listOf(from, stops.last()),
                        maneuvers = emptyList(),
                        totalMeters = 500.0,
                        totalSeconds = 60.0,
                        cumulative = doubleArrayOf(0.0, 500.0),
                    )
                )
            },
        )

        val missingKey = router.routeWithOutcome(GeoPoint(12.9, 77.5), listOf(GeoPoint(13.0, 77.6)))
        assertEquals(RouteError.MISSING_API_KEY, (missingKey as RouteOutcome.Failure).error)

        val invalidCoord = router.routeWithOutcome(GeoPoint(95.0, 77.5), listOf(GeoPoint(13.0, 77.6)))
        assertEquals(RouteError.INVALID_REQUEST, (invalidCoord as RouteOutcome.Failure).error)

        val routesSuccess = router.routeWithOutcome(
            GeoPoint(12.9, 77.5),
            listOf(GeoPoint(13.0, 77.6)),
            mode = MapProviderMode.ROUTES,
        )
        assertTrue(routesSuccess is RouteOutcome.Success)

        val osmOutcome = router.routeWithOutcome(
            GeoPoint(12.9, 77.5),
            listOf(GeoPoint(13.0, 77.6)),
            mode = MapProviderMode.OSM,
        )
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (osmOutcome as RouteOutcome.Failure).error)

        val osmSuccessRouter = RouteRouter(
            activeModeProvider = { MapProviderMode.OSM },
            apiKeyProvider = { "" },
            dispatchers = testDispatchers(dispatcher),
            osmFetcher = { from, stops ->
                RouteOutcome.Success(
                    Route(
                        geometry = listOf(from, stops.last()),
                        maneuvers = emptyList(),
                        totalMeters = 420.0,
                        totalSeconds = 50.0,
                        cumulative = doubleArrayOf(0.0, 420.0),
                    )
                )
            },
        )
        val osmSuccess = osmSuccessRouter.routeWithOutcome(
            GeoPoint(12.9, 77.5),
            listOf(GeoPoint(13.0, 77.6)),
        )
        assertTrue(osmSuccess is RouteOutcome.Success)
        assertEquals(420.0, (osmSuccess as RouteOutcome.Success).route.totalMeters, 0.01)
    }

    @Test(expected = SecurityException::class)
    fun readBoundedUtf8_rejectsOversizedPayloads() {
        val stream = ByteArrayInputStream(ByteArray(128))
        RouterSupport.readBoundedUtf8(stream, maxBytes = 64)
    }

    @Test
    fun googleApiKeyVerifier_dispatchesAndRejectsBlankOrOsm() {
        val blank = GoogleApiKeyVerifier.verify(MapProviderMode.DIRECTIONS, "   ")
        assertEquals(RouteError.MISSING_API_KEY, (blank as RouteOutcome.Failure).error)

        val osm = GoogleApiKeyVerifier.verify(MapProviderMode.OSM, "AIzaSy123")
        assertEquals(RouteError.INVALID_REQUEST, (osm as RouteOutcome.Failure).error)

        var dirCalledWithKey: String? = null
        var routesCalledWithKey: String? = null
        val okRoute = Route(
            geometry = listOf(GoogleApiKeyVerifier.PROBE_FROM, GoogleApiKeyVerifier.PROBE_TO),
            maneuvers = emptyList(),
            totalMeters = 150.0,
            totalSeconds = 20.0,
            cumulative = doubleArrayOf(0.0, 150.0),
        )

        val dirRes = GoogleApiKeyVerifier.verify(
            mode = MapProviderMode.DIRECTIONS,
            apiKey = "  AIzaDirKey  ",
            directionsFetcher = { key, _, _ ->
                dirCalledWithKey = key
                RouteOutcome.Success(okRoute)
            },
        )
        assertTrue(dirRes is RouteOutcome.Success)
        assertEquals("AIzaDirKey", dirCalledWithKey)

        val routesRes = GoogleApiKeyVerifier.verify(
            mode = MapProviderMode.ROUTES,
            apiKey = "AIzaRoutesKey",
            routesFetcher = { key, _, _ ->
                routesCalledWithKey = key
                RouteOutcome.Failure(RouteError.REQUEST_DENIED, "Routes API disabled")
            },
        )
        assertEquals(RouteError.REQUEST_DENIED, (routesRes as RouteOutcome.Failure).error)
        assertEquals("AIzaRoutesKey", routesCalledWithKey)
    }
}
