package io.github.saltmango.navbeam.dash.coordinator

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.engine.DefaultNavigationEngine
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import io.github.saltmango.navbeam.nav.engine.NavigationState
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import io.github.saltmango.navbeam.nav.routing.Route
import io.github.saltmango.navbeam.nav.routing.RouteError
import io.github.saltmango.navbeam.nav.routing.RouteOutcome
import io.github.saltmango.navbeam.core.map.RouteProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashNavigationCoordinatorTest {

    private class FakeTimeSource : TimeSource {
        var nowMs = 10_000L
        override fun wallTimeMs(): Long = nowMs
        override fun monotonicNanos(): Long = nowMs * 1_000_000L
    }

    private fun testDispatchers(dispatcher: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
        override val location: CoroutineDispatcher = dispatcher
        override val rendering: CoroutineDispatcher = dispatcher
        override val encoder: CoroutineDispatcher = dispatcher
        override val networking: CoroutineDispatcher = dispatcher
    }

    private fun sampleRoute(): Route {
        val geometry = listOf(
            GeoPoint(12.9716, 77.5946),
            GeoPoint(12.9726, 77.5956),
            GeoPoint(12.9736, 77.5966),
        )
        return Route(
            geometry = geometry,
            maneuvers = listOf(
                Maneuver(ManeuverType.TURN_LEFT, "Turn left onto MG Rd", geometry[1], 150.0),
            ),
            totalMeters = 300.0,
            totalSeconds = 60.0,
            cumulative = doubleArrayOf(0.0, 150.0, 300.0),
        )
    }

    @Test
    fun locationSample_updatesRouteProgressCuesAndWatchdogTracksGpsDrops() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val timeSource = FakeTimeSource()
        var currentLoc: NavigationLocation? = NavigationLocation(12.9716, 77.5946, 5f, 45f, 5f, timeSource.nowMs, timeSource.monotonicNanos())
        val announcedCues = mutableListOf<Pair<Maneuver?, Double>>()
        val navStates = mutableListOf<NavigationState>()
        var locationUpdateCalls = 0

        val router = RouteProvider { _, _ -> RouteOutcome.Success(sampleRoute()) }

        val coordinator = DashNavigationCoordinator(
            navEngine = DefaultNavigationEngine(timeSource),
            routeProvider = router,
            announceCue = { m, dist, _ -> announcedCues += m to dist },
            lastKnownLocationProvider = { currentLoc },
            timeSource = timeSource,
            dispatchers = dispatchers,
            scope = backgroundScope,
        )
        coordinator.onNavigationState = { navStates += it }
        coordinator.onLocationUpdated = { locationUpdateCalls++ }

        coordinator.setDestination("Office", 12.9736, 77.5966)
        runCurrent()

        assertTrue(coordinator.state.value.hasDestination)
        assertTrue(coordinator.state.value.hasRoute)

        coordinator.onLocationSample(currentLoc)
        assertEquals(NavigationGpsStatus.GOOD, coordinator.state.value.gpsStatus)
        assertEquals(1, locationUpdateCalls)
        assertTrue(navStates.isNotEmpty())

        // Advance near turn so ManeuverAnnounce fires.
        timeSource.nowMs += 2_000L
        currentLoc = NavigationLocation(12.9725, 77.5955, 8f, 45f, 5f, timeSource.nowMs, timeSource.monotonicNanos())
        coordinator.onLocationSample(currentLoc)
        assertTrue("Expected voice maneuver cue", announcedCues.any { it.first?.type == ManeuverType.TURN_LEFT })

        // Silence > 5s causes watchdog to transition GOOD -> WEAK/LOST and increment drop counter.
        timeSource.nowMs += 15_000L
        coordinator.onWatchdogTick()
        assertEquals(NavigationGpsStatus.LOST, coordinator.state.value.gpsStatus)
        assertTrue(coordinator.telemetryStats().gpsDropsCount >= 1)

        coordinator.exitNavigation()
        assertFalse(coordinator.state.value.hasDestination)
        assertFalse(coordinator.state.value.hasRoute)
    }

    @Test
    fun offRouteFixes_deduplicateInFlightRerouteRequests() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val timeSource = FakeTimeSource()
        var routeFetchCount = 0

        val router = RouteProvider { _, _ ->
            routeFetchCount++
            if (routeFetchCount == 1) {
                RouteOutcome.Success(sampleRoute())
            } else {
                RouteOutcome.Failure(RouteError.NETWORK_ERROR, "offline")
            }
        }

        val origin = NavigationLocation(12.9716, 77.5946, 5f, 45f, 5f, timeSource.nowMs, timeSource.monotonicNanos())
        val coordinator = DashNavigationCoordinator(
            navEngine = DefaultNavigationEngine(timeSource),
            routeProvider = router,
            announceCue = { _, _, _ -> },
            lastKnownLocationProvider = { origin },
            timeSource = timeSource,
            dispatchers = dispatchers,
            scope = backgroundScope,
        )

        coordinator.setDestination("Office", 12.9736, 77.5966)
        runCurrent()
        assertEquals(1, routeFetchCount)

        // Feed consecutive far-off-route samples (>45m off route for >=5s) before running launched reroute job.
        val farLoc1 = NavigationLocation(13.0500, 77.7000, 10f, 0f, 5f, timeSource.nowMs + 1_000L, (timeSource.nowMs + 1_000L) * 1_000_000L)
        timeSource.nowMs += 1_000L
        coordinator.onLocationSample(farLoc1)

        val farLoc2 = NavigationLocation(13.0510, 77.7010, 10f, 0f, 5f, timeSource.nowMs + 6_000L, (timeSource.nowMs + 6_000L) * 1_000_000L)
        timeSource.nowMs += 6_000L
        coordinator.onLocationSample(farLoc2)

        val farLoc3 = NavigationLocation(13.0520, 77.7020, 10f, 0f, 5f, timeSource.nowMs + 6_000L, (timeSource.nowMs + 6_000L) * 1_000_000L)
        timeSource.nowMs += 6_000L
        coordinator.onLocationSample(farLoc3)

        runCurrent()
        // Initial fetch (1) + single debounced reroute (1) = 2 total fetches.
        assertEquals(2, routeFetchCount)
        assertEquals(1, coordinator.telemetryStats().rerouteCount)

        // Because the reroute failed, recalculating should have been cleared and another retry
        // should be possible after the cooldown elapses.
        assertFalse(coordinator.state.value.recalculating)

        val farLoc4 = NavigationLocation(13.0530, 77.7030, 10f, 0f, 5f, timeSource.nowMs + 7_000L, (timeSource.nowMs + 7_000L) * 1_000_000L)
        timeSource.nowMs += 7_000L
        coordinator.onLocationSample(farLoc4)

        val farLoc5 = NavigationLocation(13.0540, 77.7040, 10f, 0f, 5f, timeSource.nowMs + 3_000L, (timeSource.nowMs + 3_000L) * 1_000_000L)
        timeSource.nowMs += 3_000L
        coordinator.onLocationSample(farLoc5)
        runCurrent()

        assertEquals(3, routeFetchCount)
        assertEquals(2, coordinator.telemetryStats().rerouteCount)
    }

    @Test
    fun setDestination_withPrecomputedRouteAppliesImmediatelyWithoutCallingRouter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val timeSource = FakeTimeSource()
        var routerCalls = 0
        val router = RouteProvider { _, _ ->
            routerCalls++
            RouteOutcome.Failure(RouteError.NETWORK_ERROR, "offline")
        }

        val coordinator = DashNavigationCoordinator(
            navEngine = DefaultNavigationEngine(timeSource),
            routeProvider = router,
            announceCue = { _, _, _ -> },
            lastKnownLocationProvider = { null },
            timeSource = timeSource,
            dispatchers = dispatchers,
            scope = backgroundScope,
        )

        val precomputed = sampleRoute()
        coordinator.setDestination(
            name = "Saved Spot",
            lat = 12.9736,
            lng = 77.5966,
            precomputedRoute = precomputed,
        )
        runCurrent()

        assertEquals(0, routerCalls)
        assertTrue(coordinator.state.value.hasDestination)
        assertTrue(coordinator.state.value.hasRoute)
        assertEquals(precomputed.geometry, coordinator.state.value.routePoints)
        assertEquals(300.0, coordinator.state.value.remainingMeters ?: 0.0, 0.01)
        assertEquals(0f, coordinator.state.value.routeProgressFraction ?: -1f, 0.001f)

        // Advance halfway along the 300m route and verify routeProgressFraction updates monotonically.
        timeSource.nowMs += 2_000L
        coordinator.onLocationSample(
            NavigationLocation(
                12.9726,
                77.5956,
                10f,
                45f,
                5f,
                timeSource.nowMs,
                timeSource.monotonicNanos(),
            )
        )
        val halfwayFraction = coordinator.state.value.routeProgressFraction ?: 0f
        assertTrue("Expected progress fraction in (0.3, 0.7), got $halfwayFraction", halfwayFraction in 0.3f..0.7f)

        val routeCards = mutableListOf<Triple<String, Double?, Double?>>()
        coordinator.onDestinationCardChanged = { name, lat, lng ->
            routeCards += Triple(name, lat, lng)
        }

        coordinator.exitNavigation()
        assertEquals(null, coordinator.state.value.routeProgressFraction)
        assertEquals(null, coordinator.state.value.destinationName)
        assertEquals(null, coordinator.state.value.destLatLng)
        assertFalse(coordinator.state.value.hasDestination)
        assertFalse(coordinator.state.value.hasRoute)
        assertTrue(coordinator.state.value.routePoints.isEmpty())
        assertEquals(Triple("NavBeam", null, null), routeCards.lastOrNull())
    }

    @Test
    fun onLocationSample_exposesGpsSpeedWhenFixValidAndClearsWhenLost() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = testDispatchers(dispatcher)
        val timeSource = FakeTimeSource()
        val coordinator = DashNavigationCoordinator(
            navEngine = DefaultNavigationEngine(timeSource),
            routeProvider = { _, _ -> RouteOutcome.Failure(RouteError.NETWORK_ERROR, "offline") },
            announceCue = { _, _, _ -> },
            lastKnownLocationProvider = { null },
            timeSource = timeSource,
            dispatchers = dispatchers,
            scope = backgroundScope,
        )

        coordinator.onLocationSample(
            NavigationLocation(
                12.9716,
                77.5946,
                13.5f,
                0f,
                5f,
                timeSource.nowMs,
                timeSource.monotonicNanos(),
            )
        )
        assertEquals(13.5f, coordinator.state.value.gpsSpeedMps ?: -1f, 0.001f)

        coordinator.onLocationSample(
            NavigationLocation(
                12.9717,
                77.5947,
                -2f,
                0f,
                5f,
                timeSource.nowMs + 1_000L,
                (timeSource.nowMs + 1_000L) * 1_000_000L,
            )
        )
        assertEquals(0f, coordinator.state.value.gpsSpeedMps ?: -1f, 0.001f)

        // Advance past GPS loss timeout and trigger watchdog tick directly.
        timeSource.nowMs += 30_000L
        coordinator.onWatchdogTick()
        assertEquals(NavigationGpsStatus.LOST, coordinator.state.value.gpsStatus)
        assertEquals(null, coordinator.state.value.gpsSpeedMps)
    }
}
