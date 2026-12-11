package io.github.saltmango.navbeam.nav.engine

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationEngineTest {

    private class FakeTimeSource : TimeSource {
        var timeMs = 1000L
        override fun wallTimeMs() = timeMs
        override fun monotonicNanos() = timeMs * 1_000_000L
    }

    @Test
    fun testBasicProgressTracking() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        val geom = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 0.001),
            GeoPoint(0.0, 0.002),
            GeoPoint(0.0, 0.003),
        )
        val cumulative = doubleArrayOf(0.0, 111.0, 222.0, 333.0)

        val maneuvers = listOf(
            Maneuver(ManeuverType.CONTINUE, "Go straight", GeoPoint(0.0, 0.002), 222.0)
        )

        val route = CompiledRoute(
            geometry = geom,
            maneuvers = maneuvers,
            totalMeters = 333.0,
            totalSeconds = 60.0,
            cumulative = cumulative,
        )

        engine.setDestination(Destination("Home", 0.0, 0.003))
        engine.setRoute(route)

        val state = engine.currentState()
        assertEquals(333.0, state.progress.remainingDistance ?: 0.0, 0.5)

        val loc1 = NavigationLocation(
            latitude = 0.0,
            longitude = 0.0,
            speedMps = 5f,
            bearing = 90f,
            accuracy = 5f,
            timeMs = 1000L,
            elapsedRealtimeNanos = 1_000_000_000L,
        )

        var result = engine.onLocation(loc1)
        assertEquals(333.0, result.state.progress.remainingDistance ?: 0.0, 5.0)
        assertEquals(NavigationGpsStatus.GOOD, result.state.gps.gpsStatus)

        val loc2 = NavigationLocation(
            latitude = 0.0,
            longitude = 0.0005,
            speedMps = 10f,
            bearing = 90f,
            accuracy = 5f,
            timeMs = 6000L,
            elapsedRealtimeNanos = 6_000_000_000L,
        )
        timeSource.timeMs = 6000L

        result = engine.onLocation(loc2)
        assertEquals(277.5, result.state.progress.remainingDistance ?: 0.0, 5.0)

        timeSource.timeMs = 15000L
        result = engine.onLocation(null)
        assertEquals(NavigationGpsStatus.LOST, result.state.gps.gpsStatus)
    }

    @Test
    fun testOffRouteAndRerouteEvent() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        val geom = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001))
        val cumulative = doubleArrayOf(0.0, 111.0)
        val route = CompiledRoute(
            geometry = geom,
            maneuvers = emptyList(),
            totalMeters = 111.0,
            totalSeconds = 20.0,
            cumulative = cumulative,
        )

        val dest = Destination("Office", 0.0, 0.001)
        engine.setDestination(dest)
        engine.setRoute(route)

        val offLoc1 = NavigationLocation(
            latitude = 0.002,
            longitude = 0.0,
            speedMps = 10f,
            bearing = 0f,
            accuracy = 5f,
            timeMs = 10000L,
            elapsedRealtimeNanos = 10_000_000_000L,
        )
        timeSource.timeMs = 10000L
        var result = engine.onLocation(offLoc1)
        assertTrue(result.state.progress.offRoute)
        assertNull(result.event)

        val offLoc2 = NavigationLocation(
            latitude = 0.002,
            longitude = 0.0,
            speedMps = 10f,
            bearing = 0f,
            accuracy = 5f,
            timeMs = 13000L,
            elapsedRealtimeNanos = 13_000_000_000L,
        )
        timeSource.timeMs = 13000L
        result = engine.onLocation(offLoc2)
        assertTrue(result.state.progress.offRoute)

        assertNotNull(result.event)
        assertTrue(result.event is NavigationEvent.RequestReroute)
        val rr = result.event as NavigationEvent.RequestReroute
        assertEquals(dest, rr.destination)
    }

    @Test
    fun clearRerouting_resetsRecalculatingAndAllowsFutureRerouteAfterCooldown() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        val route = CompiledRoute(
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001)),
            maneuvers = emptyList(),
            totalMeters = 111.0,
            totalSeconds = 20.0,
            cumulative = doubleArrayOf(0.0, 111.0),
        )
        engine.setDestination(Destination("Office", 0.0, 0.001))
        engine.setRoute(route)

        // First off-route streak triggers RequestReroute
        timeSource.timeMs = 10_000L
        engine.onLocation(NavigationLocation(0.002, 0.0, 10f, 0f, 5f, timeSource.timeMs, 1L))
        timeSource.timeMs = 13_000L
        val firstReroute = engine.onLocation(NavigationLocation(0.002, 0.0, 10f, 0f, 5f, timeSource.timeMs, 2L))
        assertTrue(firstReroute.event is NavigationEvent.RequestReroute)
        assertTrue(firstReroute.state.progress.recalculating)

        // Simulated reroute failure clears rerouting so ETA and future reroutes are not stuck
        engine.clearRerouting()
        assertFalse(engine.currentState().progress.recalculating)

        // Advance past cooldown and remain off-route: another RequestReroute can fire
        timeSource.timeMs = 20_000L
        val res1 = engine.onLocation(NavigationLocation(0.002, 0.0, 10f, 0f, 5f, timeSource.timeMs, 3L))
        assertNull(res1.event)
        timeSource.timeMs = 23_000L
        val res2 = engine.onLocation(NavigationLocation(0.002, 0.0, 10f, 0f, 5f, timeSource.timeMs, 4L))
        assertTrue(res2.event is NavigationEvent.RequestReroute)
    }

    @Test
    fun trafficEta_preservedDuringStationaryAndLowSpeedStart() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        // 10 km route with 600s (10 min) Google traffic-aware duration
        val route = CompiledRoute(
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.09)),
            maneuvers = emptyList(),
            totalMeters = 10_000.0,
            totalSeconds = 600.0,
            cumulative = doubleArrayOf(0.0, 10_000.0),
        )
        engine.setDestination(Destination("Cafe", 0.0, 0.09))
        engine.setRoute(route)

        // 2 low-speed/stopped samples should remain anchored to 600s, not jump to 10000/3 = 3333s
        timeSource.timeMs = 2_000L
        val r1 = engine.onLocation(NavigationLocation(0.0, 0.0, 0.5f, 90f, 5f, timeSource.timeMs, 1L))
        assertEquals(600, r1.state.progress.etaSeconds)

        timeSource.timeMs = 4_000L
        val r2 = engine.onLocation(NavigationLocation(0.0, 0.0, 1.0f, 90f, 5f, timeSource.timeMs, 2L))
        assertEquals(600, r2.state.progress.etaSeconds)
    }

    @Test
    fun setRoute_resetsArrivalFlagSoNewRouteToCloseStartDoesNotSuppressOrLeak() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        val shortRoute = CompiledRoute(
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0002)),
            maneuvers = emptyList(),
            totalMeters = 22.0,
            totalSeconds = 5.0,
            cumulative = doubleArrayOf(0.0, 22.0),
        )
        engine.setDestination(Destination("Stop1", 0.0, 0.0002))
        engine.setRoute(shortRoute)
        val arriveRes = engine.onLocation(NavigationLocation(0.0, 0.0001, 2f, 90f, 5f, timeSource.timeMs, 1L))
        assertTrue(arriveRes.event is NavigationEvent.Arrived)

        // Setting a second short route should emit Arrived again cleanly
        engine.setRoute(shortRoute)
        timeSource.timeMs += 1_000L
        val arriveRes2 = engine.onLocation(NavigationLocation(0.0, 0.0001, 2f, 90f, 5f, timeSource.timeMs, 2L))
        assertTrue(arriveRes2.event is NavigationEvent.Arrived)
    }

    @Test
    fun longRouteBinarySearchAndManeuverSelection_tracksExactWindowAndNextTwoTurns() {
        val timeSource = FakeTimeSource()
        val engine = DefaultNavigationEngine(timeSource)

        val count = 500
        val geom = List(count + 1) { i -> GeoPoint(0.0, i * 0.0001) }
        val cumulative = DoubleArray(count + 1)
        for (i in 1..count) {
            cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(geom[i - 1], geom[i])
        }
        val totalM = cumulative.last()
        val mDepart = Maneuver(ManeuverType.DEPART, "Start", geom[0], 0.0)
        val m1 = Maneuver(ManeuverType.TURN_LEFT, "Left at 100", geom[100], cumulative[100])
        val m2 = Maneuver(ManeuverType.TURN_RIGHT, "Right at 250", geom[250], cumulative[250])
        val m3 = Maneuver(ManeuverType.ARRIVE, "Arrive", geom[count], totalM)

        val route = CompiledRoute(
            geometry = geom,
            maneuvers = listOf(mDepart, m1, m2, m3),
            totalMeters = totalM,
            totalSeconds = 300.0,
            cumulative = cumulative,
        )
        engine.setDestination(Destination("End", geom.last().lat, geom.last().lng))
        engine.setRoute(route)

        // Jump ahead to segment 200 (past m1, approaching m2 then m3).
        val res = engine.onLocation(
            NavigationLocation(0.0, 200 * 0.0001, 15f, 90f, 5f, timeSource.timeMs, 1L),
        )
        assertEquals(totalM - cumulative[200], res.state.progress.remainingDistance ?: 0.0, 2.0)
        assertEquals(m2, res.state.maneuver.nextManeuver)
        assertEquals(m3, res.state.maneuver.secondaryManeuver)
    }
}
