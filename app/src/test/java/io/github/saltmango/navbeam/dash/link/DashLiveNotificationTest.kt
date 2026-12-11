package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.dash.coordinator.LinkConnectionStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashLiveNotificationTest {

    @Test
    fun format_freeRoamStreamingOmitsPromotionAndProgress() {
        val content = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                hasDestination = false,
                hasRoute = false,
            ),
            nowMs = 1_000_000L,
        )

        assertEquals("NavBeam — Live on dash", content.title)
        assertNull(content.shortCriticalText)
        assertNull(content.progressPermille)
        assertFalse(content.requestPromotedOngoing)
        assertFalse(content.indeterminate)
        assertNull(content.whenMs)
    }

    @Test
    fun format_activeNavigationProducesLiveUpdateContentAndBoundedChipText() {
        val now = 1_000_000L
        val content = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Nandi Hills",
                hasDestination = true,
                hasRoute = true,
                maneuver = "Turn left onto NH 44",
                nextTurnDistanceM = 244.0,
                remainingMeters = 12_450.0,
                routeProgressFraction = 0.625f,
                etaMinutes = 18,
                etaArrival = "10:18 AM",
                etaArrivalMs = now + 18 * 60_000L,
            ),
            nowMs = now,
        )

        assertEquals("240 m · Turn left onto NH 44", content.title)
        assertEquals("12 km left · 18 min · ETA 10:18 AM", content.text)
        assertEquals("Nandi Hills", content.subText)
        assertEquals("18 min", content.shortCriticalText)
        assertTrue((content.shortCriticalText?.length ?: 0) <= 7)
        assertEquals(625, content.progressPermille)
        assertFalse(content.indeterminate)
        assertTrue(content.requestPromotedOngoing)
        assertEquals(now + 18 * 60_000L, content.whenMs)
    }

    @Test
    fun format_longEtaRerouteAndArrivalRespectChipCharacterBudget() {
        val now = 5_000_000L
        val longTrip = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Mysuru",
                hasDestination = true,
                hasRoute = true,
                etaMinutes = 145,
                routeProgressFraction = 0.2f,
            ),
            nowMs = now,
        )
        assertEquals("2h 25m", longTrip.shortCriticalText)
        assertTrue(longTrip.shortCriticalText!!.length <= 7)

        val rerouting = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Mysuru",
                hasDestination = true,
                hasRoute = true,
                offRoute = true,
                recalculating = true,
            ),
            nowMs = now,
        )
        assertEquals("Reroute", rerouting.shortCriticalText)
        assertEquals("Rerouting…", rerouting.title)
        assertTrue(rerouting.indeterminate)
        assertNull(rerouting.whenMs)

        val arrived = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Mysuru",
                hasDestination = true,
                hasRoute = true,
                arrived = true,
            ),
            nowMs = now,
        )
        assertEquals("Arrived", arrived.shortCriticalText)
        assertEquals(DashNotificationFormatter.PROGRESS_MAX, arrived.progressPermille)
        assertFalse(arrived.indeterminate)
    }

    @Test
    fun shouldPublishUpdate_throttlesFrequentMinorUpdatesButPublishesStateTransitionsImmediately() {
        val now = 10_000L
        val first = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Cafe",
                hasDestination = true,
                hasRoute = true,
                maneuver = "Head north",
                nextTurnDistanceM = 500.0,
                remainingMeters = 2_000.0,
                routeProgressFraction = 0.50f,
                etaMinutes = 5,
            ),
            nowMs = now,
        )
        assertTrue(DashNotificationFormatter.shouldPublishUpdate(null, first, now, 0L))

        val minorTick = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Cafe",
                hasDestination = true,
                hasRoute = true,
                maneuver = "Head north",
                nextTurnDistanceM = 480.0,
                remainingMeters = 1_980.0,
                routeProgressFraction = 0.52f,
                etaMinutes = 5,
            ),
            nowMs = now + 400L,
        )
        // Only 400ms elapsed (< 1500ms throttle window) -> suppress minor update.
        assertFalse(DashNotificationFormatter.shouldPublishUpdate(first, minorTick, now + 400L, now))
        // After throttle window passes -> allow update.
        assertTrue(
            DashNotificationFormatter.shouldPublishUpdate(
                first,
                minorTick,
                now + DashNotificationFormatter.MIN_UPDATE_INTERVAL_MS,
                now,
            )
        )

        val rerouteTick = DashNotificationFormatter.format(
            DashLiveNotificationState(
                stage = LinkConnectionStage.STREAMING,
                destinationName = "Cafe",
                hasDestination = true,
                hasRoute = true,
                offRoute = true,
                recalculating = true,
            ),
            nowMs = now + 200L,
        )
        // Indeterminate/rerouting state transition publishes immediately without waiting for throttle window.
        assertTrue(DashNotificationFormatter.shouldPublishUpdate(first, rerouteTick, now + 200L, now))
    }
}
