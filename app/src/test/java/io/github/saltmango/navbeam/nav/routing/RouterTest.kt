package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.map.EmptyPreview
import io.github.saltmango.navbeam.core.map.EmptySearch
import io.github.saltmango.navbeam.core.map.EmptyZoneStore
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.core.map.RecordingDashRenderer
import io.github.saltmango.navbeam.system.directions.DirectionsMapSystem
import io.github.saltmango.navbeam.system.directions.GoogleDirectionsRouter
import io.github.saltmango.navbeam.system.google_shared.GoogleAndroidAppIdentity
import io.github.saltmango.navbeam.system.google_shared.GoogleAndroidHeaders
import io.github.saltmango.navbeam.system.google_shared.GoogleMapFeatures
import io.github.saltmango.navbeam.system.google_shared.GoogleMapSupport
import io.github.saltmango.navbeam.system.google_shared.GoogleUrlConnectionFactory
import io.github.saltmango.navbeam.system.osm.OsmMapSystem
import io.github.saltmango.navbeam.system.routes.GoogleRoutesRouter
import io.github.saltmango.navbeam.system.routes.RoutesMapSystem
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun routeProvidersValidateInputsAndPreserveOutcomes() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val features = GoogleMapFeatures(EmptySearch, RecordingDashRenderer(), EmptyPreview)
        val from = GeoPoint(12.9, 77.5)
        val to = GeoPoint(13.0, 77.6)
        fun route(meters: Double) = RouteOutcome.Success(
            Route(listOf(from, to), emptyList(), meters, 60.0, cumulative = doubleArrayOf(0.0, meters))
        )
        val directions = DirectionsMapSystem(MapKeyStore { "" }, dispatchers, features) { _, _, _ ->
            error("No request should reach Directions with bad input or a missing key")
        }
        val routes = RoutesMapSystem(MapKeyStore { "routes-key" }, dispatchers, features) { key, _, _ ->
            assertEquals("routes-key", key)
            route(500.0)
        }
        val osm = OsmMapSystem(EmptyZoneStore, EmptySearch, RecordingDashRenderer(), EmptyPreview, dispatchers) { _, _ ->
            route(420.0)
        }
        val unavailableOsm = OsmMapSystem(
            EmptyZoneStore, EmptySearch, RecordingDashRenderer(), EmptyPreview, dispatchers,
        ) { _, _ -> RouteOutcome.Failure(RouteError.PROVIDER_UNAVAILABLE, "Offline engine unavailable") }

        val missingKey = directions.router.route(from, listOf(to))
        assertEquals(RouteError.MISSING_API_KEY, (missingKey as RouteOutcome.Failure).error)
        val invalidCoord = directions.router.route(GeoPoint(95.0, 77.5), listOf(to))
        assertEquals(RouteError.INVALID_REQUEST, (invalidCoord as RouteOutcome.Failure).error)
        val noStops = routes.router.route(from, emptyList())
        assertEquals(RouteError.INVALID_REQUEST, (noStops as RouteOutcome.Failure).error)
        assertTrue(routes.router.route(from, listOf(to)) is RouteOutcome.Success)
        val osmOutcome = unavailableOsm.router.route(from, listOf(to))
        assertEquals(RouteError.PROVIDER_UNAVAILABLE, (osmOutcome as RouteOutcome.Failure).error)
        val osmSuccess = osm.router.route(from, listOf(to))
        assertTrue(osmSuccess is RouteOutcome.Success)
        assertEquals(420.0, (osmSuccess as RouteOutcome.Success).route.totalMeters, 0.01)
    }

    @Test(expected = SecurityException::class)
    fun readBoundedUtf8_rejectsOversizedPayloads() {
        val stream = ByteArrayInputStream(ByteArray(128))
        RouterSupport.readBoundedUtf8(stream, maxBytes = 64)
    }

    @Test
    fun googleConfigVerificationProbesEachEndpointAndRejectsBlankOrOsmKeys() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val features = GoogleMapFeatures(EmptySearch, RecordingDashRenderer(), EmptyPreview)
        val okRoute = Route(
            geometry = listOf(GoogleMapSupport.PROBE_FROM, GoogleMapSupport.PROBE_TO),
            maneuvers = emptyList(),
            totalMeters = 150.0,
            totalSeconds = 20.0,
            cumulative = doubleArrayOf(0.0, 150.0),
        )
        var dirCalledWithKey: String? = null
        var routesCalledWithKey: String? = null
        val directions = DirectionsMapSystem(MapKeyStore { "" }, dispatchers, features) { key, from, stops ->
            assertEquals(GoogleMapSupport.PROBE_FROM, from)
            assertEquals(listOf(GoogleMapSupport.PROBE_TO), stops)
            dirCalledWithKey = key
            RouteOutcome.Success(okRoute)
        }
        val routes = RoutesMapSystem(MapKeyStore { "" }, dispatchers, features) { key, _, _ ->
            routesCalledWithKey = key
            RouteOutcome.Failure(RouteError.REQUEST_DENIED, "Routes API disabled")
        }
        val osm = OsmMapSystem(
            EmptyZoneStore, EmptySearch, RecordingDashRenderer(), EmptyPreview, dispatchers,
        ) { _, _ -> error("OSM has no key to probe") }

        val blank = directions.capabilities.verifyConfig("   ")
        assertEquals(RouteError.MISSING_API_KEY, (blank as RouteOutcome.Failure).error)
        assertNull(dirCalledWithKey)
        val invalid = osm.capabilities.verifyConfig("AIzaSy123")
        assertEquals(RouteError.INVALID_REQUEST, (invalid as RouteOutcome.Failure).error)
        assertTrue(directions.capabilities.verifyConfig("  AIzaDirKey  ") is RouteOutcome.Success)
        assertEquals("AIzaDirKey", dirCalledWithKey)
        val routesRes = routes.capabilities.verifyConfig("AIzaRoutesKey")
        assertEquals(RouteError.REQUEST_DENIED, (routesRes as RouteOutcome.Failure).error)
        assertEquals("AIzaRoutesKey", routesCalledWithKey)
    }

    @Test
    fun parseRoutesOutcome_parsesProtobufDurationStrings() {
        val routesJson = """
            {
              "routes": [
                {
                  "polyline": { "encodedPolyline": "$overviewPolyline" },
                  "legs": [
                    {
                      "distanceMeters": 950,
                      "duration": "185s",
                      "staticDuration": "150s",
                      "steps": [
                        {
                          "startLocation": { "latLng": { "latitude": 12.9716, "longitude": 77.5946 } },
                          "navigationInstruction": {
                            "maneuver": "TURN_RIGHT",
                            "instructions": "Turn right"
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
        assertEquals(950.0, route.totalMeters, 0.01)
        assertEquals(185.0, route.totalSeconds, 0.01)
        assertEquals(150.0, route.staticSeconds, 0.01)
    }

    @Test
    fun androidRestrictedApiKeyHeadersAppliedIndependentlyToDirectionsAndRoutes() {
        class RecordingHttpConn : HttpURLConnection(URL("https://example.com")) {
            val headers = linkedMapOf<String, String>()
            override fun setRequestProperty(key: String?, value: String?) {
                if (key != null && value != null) headers[key] = value
            }
            override fun disconnect() = Unit
            override fun usingProxy(): Boolean = false
            override fun connect() = Unit
        }

        val identity = GoogleAndroidAppIdentity("io.github.saltmango.navbeam", "AB".repeat(20))
        val dirConn = RecordingHttpConn()
        GoogleDirectionsRouter.applyAndroidHeaders(dirConn, identity)
        assertEquals("io.github.saltmango.navbeam", dirConn.headers["X-Android-Package"])
        assertEquals("AB".repeat(20), dirConn.headers["X-Android-Cert"])

        val routesConn = RecordingHttpConn()
        GoogleRoutesRouter.applyAndroidHeaders(routesConn, identity)
        assertEquals("io.github.saltmango.navbeam", routesConn.headers["X-Android-Package"])
        assertEquals("AB".repeat(20), routesConn.headers["X-Android-Cert"])

        val emptyConn = RecordingHttpConn()
        GoogleRoutesRouter.applyAndroidHeaders(emptyConn, null)
        assertTrue(emptyConn.headers.isEmpty())

        val sha1 = GoogleAndroidHeaders.sha1HexUppercase(byteArrayOf(1, 2, 3, 4))
        assertEquals(40, sha1.length)
        assertEquals(sha1, sha1.uppercase())
    }

    @Test
    fun buildDirectionsUrl_andRoutesBody_includeAvoidPreferences() {
        val from = GeoPoint(12.9716, 77.5946)
        val dest = GeoPoint(13.0100, 77.6200)
        val options = RouteOptions(avoidTolls = true, avoidHighways = true, avoidFerries = true)

        val dirUrl = GoogleDirectionsRouter.buildUrl("AIzaKey", from, listOf(dest), options = options)
        assertTrue(dirUrl.contains("avoid=tolls%7Chighways%7Cferries"))

        val defaultUrl = GoogleDirectionsRouter.buildUrl("AIzaKey", from, listOf(dest))
        assertFalse(defaultUrl.contains("avoid="))

        val routesBody = JSONObject(GoogleRoutesRouter.buildBody(from, listOf(dest), options = options))
        val modifiers = routesBody.getJSONObject("routeModifiers")
        assertTrue(modifiers.getBoolean("avoidTolls"))
        assertTrue(modifiers.getBoolean("avoidHighways"))
        assertTrue(modifiers.getBoolean("avoidFerries"))

        val defaultBody = JSONObject(GoogleRoutesRouter.buildBody(from, listOf(dest)))
        assertFalse(defaultBody.has("routeModifiers"))
    }

    @Test
    fun directionsRouter_fallsBackToDrivingOnInvalidRequestAndUsesConnectionFactory() {
        val requestedUrls = mutableListOf<String>()
        val okJson = """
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
                          "html_instructions": "Head north",
                          "polyline": { "points": "$step1Polyline" }
                        },
                        {
                          "start_location": { "lat": 12.9730, "lng": 77.5965 },
                          "maneuver": "turn-right",
                          "html_instructions": "Turn right",
                          "polyline": { "points": "$step2Polyline" }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val factory = GoogleUrlConnectionFactory { url ->
            requestedUrls += url
            val isPrimary = url.contains("mode=two_wheeler")
            val payload = if (isPrimary) """{"status":"INVALID_REQUEST"}""" else okJson
            object : HttpURLConnection(URL(url)) {
                override fun getResponseCode(): Int = 200
                override fun getInputStream(): InputStream = ByteArrayInputStream(payload.toByteArray())
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun disconnect() = Unit
                override fun usingProxy(): Boolean = false
                override fun connect() = Unit
            }
        }

        val outcome = GoogleDirectionsRouter.fetch(
            apiKey = "AIzaTestKey",
            from = GeoPoint(12.9716, 77.5946),
            stops = listOf(GeoPoint(12.9750, 77.5990)),
            options = RouteOptions(avoidTolls = true),
            connectionFactory = factory,
        )

        assertTrue(outcome is RouteOutcome.Success)
        assertEquals(2, requestedUrls.size)
        assertTrue(requestedUrls[0].contains("mode=two_wheeler"))
        assertTrue(requestedUrls[1].contains("mode=driving"))
        assertTrue(requestedUrls[1].contains("avoid=tolls"))
    }

    @Test
    fun parseDirectionsOutcome_usesExactStepIndicesOnLoopingRoute() {
        val a = GeoPoint(12.9716, 77.5946)
        val b = GeoPoint(12.9730, 77.5965)
        val c = GeoPoint(12.9745, 77.5980)
        val d = GeoPoint(12.9760, 77.5995)
        val poly1 = PolylineCodec.encode(listOf(a, b))
        val poly2 = PolylineCodec.encode(listOf(b, c, b))
        val poly3 = PolylineCodec.encode(listOf(b, d))

        val json = """
            {
              "status": "OK",
              "routes": [
                {
                  "overview_polyline": { "points": "$poly1" },
                  "legs": [
                    {
                      "distance": { "value": 900 },
                      "duration": { "value": 120 },
                      "steps": [
                        {
                          "start_location": { "lat": ${a.lat}, "lng": ${a.lng} },
                          "html_instructions": "Start",
                          "polyline": { "points": "$poly1" }
                        },
                        {
                          "start_location": { "lat": ${b.lat}, "lng": ${b.lng} },
                          "maneuver": "turn-left",
                          "html_instructions": "Loop out and back",
                          "polyline": { "points": "$poly2" }
                        },
                        {
                          "start_location": { "lat": ${b.lat}, "lng": ${b.lng} },
                          "maneuver": "turn-right",
                          "html_instructions": "Exit loop onto D Rd",
                          "polyline": { "points": "$poly3" }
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
        assertEquals(3, route.maneuvers.size)
        // Even though step 2 and step 3 both start at coordinate `b`, step 3 must occur
        // strictly after the out-and-back loop rather than matching vertex 1.
        assertTrue(route.maneuvers[2].cumulativeMeters > route.maneuvers[1].cumulativeMeters)
    }

    @Test
    fun googleRouters_respectCarTravelModeDirectly() {
        val requestedUrls = mutableListOf<String>()
        val okDirections = """
            {
              "status": "OK",
              "routes": [{
                "overview_polyline": { "points": "$overviewPolyline" },
                "legs": [{ "distance": { "value": 500 }, "duration": { "value": 60 }, "steps": [] }]
              }]
            }
        """.trimIndent()
        val okRoutes = """
            {
              "routes": [{
                "polyline": { "encodedPolyline": "$overviewPolyline" },
                "legs": [{ "distanceMeters": 500, "duration": "60s", "staticDuration": "60s", "steps": [] }]
              }]
            }
        """.trimIndent()

        val dirFactory = GoogleUrlConnectionFactory { url ->
            requestedUrls += url
            object : HttpURLConnection(URL(url)) {
                override fun getResponseCode(): Int = 200
                override fun getInputStream(): InputStream = ByteArrayInputStream(okDirections.toByteArray())
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun disconnect() = Unit
                override fun usingProxy(): Boolean = false
                override fun connect() = Unit
            }
        }
        val dirOutcome = GoogleDirectionsRouter.fetch(
            apiKey = "AIzaTestKey",
            from = GeoPoint(12.9716, 77.5946),
            stops = listOf(GeoPoint(12.9750, 77.5990)),
            options = RouteOptions(travelMode = RouteTravelMode.CAR),
            connectionFactory = dirFactory,
        )
        assertTrue(dirOutcome is RouteOutcome.Success)
        assertEquals(1, requestedUrls.size)
        assertTrue(requestedUrls[0].contains("mode=driving"))

        val routesBodyOut = ByteArrayOutputStream()
        val routesFactory = GoogleUrlConnectionFactory { url ->
            object : HttpURLConnection(URL(url)) {
                override fun getResponseCode(): Int = 200
                override fun getInputStream(): InputStream = ByteArrayInputStream(okRoutes.toByteArray())
                override fun getOutputStream(): OutputStream = routesBodyOut
                override fun disconnect() = Unit
                override fun usingProxy(): Boolean = false
                override fun connect() = Unit
            }
        }
        val routesOutcome = GoogleRoutesRouter.fetch(
            apiKey = "AIzaTestKey",
            from = GeoPoint(12.9716, 77.5946),
            stops = listOf(GeoPoint(12.9750, 77.5990)),
            options = RouteOptions(travelMode = RouteTravelMode.CAR),
            connectionFactory = routesFactory,
        )
        assertTrue(routesOutcome is RouteOutcome.Success)
        val sentBody = JSONObject(routesBodyOut.toString(Charsets.UTF_8.name()))
        assertEquals("DRIVE", sentBody.getString("travelMode"))
    }

    @Test
    fun googleRouters_requestAndParseUpToThreeRouteOptions() {
        val from = GeoPoint(12.9716, 77.5946)
        val stop = GeoPoint(12.9800, 77.6000)
        val dest = GeoPoint(13.0100, 77.6200)

        val singleDirUrl = GoogleDirectionsRouter.buildUrl("AIzaKey", from, listOf(dest))
        assertTrue(singleDirUrl.contains("alternatives=true"))
        val multiDirUrl = GoogleDirectionsRouter.buildUrl("AIzaKey", from, listOf(stop, dest))
        assertTrue(multiDirUrl.contains("alternatives=false"))

        val singleRoutesBody = JSONObject(GoogleRoutesRouter.buildBody(from, listOf(dest)))
        assertTrue(singleRoutesBody.getBoolean("computeAlternativeRoutes"))
        val multiRoutesBody = JSONObject(GoogleRoutesRouter.buildBody(from, listOf(stop, dest)))
        assertFalse(multiRoutesBody.getBoolean("computeAlternativeRoutes"))
        assertTrue(GoogleRoutesRouter.ROUTES_FIELD_MASK.contains("routes.description"))

        val alt2Polyline = PolylineCodec.encode(
            listOf(from, GeoPoint(12.9740, 77.5940), dest)
        )
        val alt3Polyline = PolylineCodec.encode(
            listOf(from, GeoPoint(12.9760, 77.6020), dest)
        )
        val alt4Polyline = PolylineCodec.encode(
            listOf(from, GeoPoint(12.9780, 77.6040), dest)
        )

        val dirJson = """
            {
              "status": "OK",
              "routes": [
                {
                  "summary": "NH 44",
                  "overview_polyline": { "points": "$overviewPolyline" },
                  "legs": [{ "distance": { "value": 1000 }, "duration": { "value": 100 }, "steps": [] }]
                },
                {
                  "summary": "Ring Rd",
                  "overview_polyline": { "points": "$alt2Polyline" },
                  "legs": [{ "distance": { "value": 1200 }, "duration": { "value": 120 }, "steps": [] }]
                },
                {
                  "summary": "Ring Rd dup",
                  "overview_polyline": { "points": "$alt2Polyline" },
                  "legs": [{ "distance": { "value": 1200 }, "duration": { "value": 120 }, "steps": [] }]
                },
                {
                  "summary": "MG Rd",
                  "overview_polyline": { "points": "$alt3Polyline" },
                  "legs": [{ "distance": { "value": 1400 }, "duration": { "value": 150 }, "steps": [] }]
                },
                {
                  "summary": "Extra 4th",
                  "overview_polyline": { "points": "$alt4Polyline" },
                  "legs": [{ "distance": { "value": 1600 }, "duration": { "value": 180 }, "steps": [] }]
                }
              ]
            }
        """.trimIndent()

        val dirOutcome = GoogleDirectionsRouter.parseOutcome(dirJson) as RouteOutcome.Success
        assertEquals(3, dirOutcome.allRoutes.size)
        assertEquals(2, dirOutcome.alternatives.size)
        assertEquals("NH 44", dirOutcome.route.summary)
        assertEquals("Ring Rd", dirOutcome.alternatives[0].summary)
        assertEquals("MG Rd", dirOutcome.alternatives[1].summary)

        val routesJson = """
            {
              "routes": [
                {
                  "description": "Fastest Way",
                  "polyline": { "encodedPolyline": "$overviewPolyline" },
                  "legs": [{ "distanceMeters": 1000, "duration": "100s", "staticDuration": "90s", "steps": [] }]
                },
                {
                  "description": "Scenic",
                  "polyline": { "encodedPolyline": "$alt2Polyline" },
                  "legs": [{ "distanceMeters": 1250, "duration": "130s", "staticDuration": "120s", "steps": [] }]
                },
                {
                  "description": "Bypass",
                  "polyline": { "encodedPolyline": "$alt3Polyline" },
                  "legs": [{ "distanceMeters": 1500, "duration": "160s", "staticDuration": "150s", "steps": [] }]
                },
                {
                  "description": "Extra",
                  "polyline": { "encodedPolyline": "$alt4Polyline" },
                  "legs": [{ "distanceMeters": 1800, "duration": "190s", "staticDuration": "180s", "steps": [] }]
                }
              ]
            }
        """.trimIndent()

        val routesOutcome = GoogleRoutesRouter.parseOutcome(routesJson) as RouteOutcome.Success
        assertEquals(3, routesOutcome.allRoutes.size)
        assertEquals("Fastest Way", routesOutcome.route.summary)
        assertEquals(1250.0, routesOutcome.alternatives[0].totalMeters, 0.01)
        assertEquals("Bypass", routesOutcome.alternatives[1].summary)
    }
}
