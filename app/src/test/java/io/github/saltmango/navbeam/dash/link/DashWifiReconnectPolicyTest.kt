package io.github.saltmango.navbeam.dash.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashWifiReconnectPolicyTest {

    @Test
    fun networkLoss_ofRequest_distinguishesCurrentAndStaleNetworks() {
        val current = Any()
        val old = Any()

        val onCurrent = NetworkLoss.ofRequest(lost = current, held = current)
        assertTrue(onCurrent.tellSockets)
        assertTrue(onCurrent.linkLost)

        val onOld = NetworkLoss.ofRequest(lost = old, held = current)
        assertTrue(onOld.tellSockets)
        assertFalse(onOld.linkLost)

        val onNull = NetworkLoss.ofRequest(lost = null, held = current)
        assertFalse(onNull.tellSockets)
        assertFalse(onNull.linkLost)
    }

    @Test
    fun networkLoss_ofWatcher_ignoresUnrelatedAndInactiveWatchers() {
        val watched = Any()
        val other = Any()

        val unrelated = NetworkLoss.ofWatcher(lost = other, watched = watched, held = watched, inForce = true)
        assertFalse(unrelated.tellSockets)
        assertFalse(unrelated.linkLost)

        val staleWatcher = NetworkLoss.ofWatcher(lost = watched, watched = watched, held = watched, inForce = false)
        assertTrue(staleWatcher.tellSockets)
        assertFalse(staleWatcher.linkLost)

        val active = NetworkLoss.ofWatcher(lost = watched, watched = watched, held = watched, inForce = true)
        assertTrue(active.tellSockets)
        assertTrue(active.linkLost)
    }

    @Test
    fun scanPolicy_classifiesGoodUnknownAndGone() {
        val now = 100_000L

        assertEquals(
            WifiSighting.GOOD,
            DashScanPolicy.look(
                entries = listOf(ScanEntry("RE_1234", levelDbm = -60, timestampMs = now - 5_000L)),
                wantedSsid = "RE_",
                prefixMatch = true,
                nowMs = now,
            ).sighting,
        )
        assertEquals(
            WifiSighting.UNKNOWN,
            DashScanPolicy.look(
                entries = listOf(ScanEntry("RE_1234", levelDbm = -88, timestampMs = now - 5_000L)),
                wantedSsid = "RE_",
                prefixMatch = true,
                nowMs = now,
            ).sighting,
        )
        assertEquals(
            WifiSighting.GONE,
            DashScanPolicy.look(
                entries = listOf(ScanEntry("RE_1234", levelDbm = -55, timestampMs = now - 70_000L)),
                wantedSsid = "RE_",
                prefixMatch = true,
                nowMs = now,
            ).sighting,
        )
        assertEquals(
            WifiSighting.UNKNOWN,
            DashScanPolicy.look(entries = emptyList(), wantedSsid = "RE_", prefixMatch = true, nowMs = now).sighting,
        )
        assertNull(DashScanPolicy.seenInScan(emptyList(), "RE_", prefixMatch = true, nowMs = now))
        assertEquals(
            false,
            DashScanPolicy.seenInScan(listOf(ScanEntry("OTHER", -50, now - 1_000L)), "RE_", prefixMatch = true, nowMs = now),
        )
    }

    @Test
    fun refusalBackoff_doublesAfterThreeVisibleRefusalsAndCapsAt30s() {
        val backoff = RefusalBackoff()
        val now = 10_000L
        val good = ScanLook(WifiSighting.GOOD, now)

        assertEquals(4_000L, backoff.pauseMs())
        repeat(3) { backoff.refused(good, now + it * 1_000L) }
        assertEquals(4_000L, backoff.pauseMs())
        assertFalse(backoff.isActive())

        backoff.refused(ScanLook(WifiSighting.GOOD, now + 4_000L), now + 4_000L)
        assertEquals(8_000L, backoff.pauseMs())
        assertTrue(backoff.isActive())

        backoff.refused(ScanLook(WifiSighting.GOOD, now + 5_000L), now + 5_000L)
        assertEquals(16_000L, backoff.pauseMs())

        backoff.refused(ScanLook(WifiSighting.GOOD, now + 6_000L), now + 6_000L)
        assertEquals(30_000L, backoff.pauseMs())

        backoff.refused(ScanLook(WifiSighting.GOOD, now + 7_000L), now + 7_000L)
        assertEquals(30_000L, backoff.pauseMs())
    }

    @Test
    fun refusalBackoff_resetsAfterTwentySecondAbsenceOrGapBetweenSightings() {
        val backoff = RefusalBackoff()
        val start = 50_000L
        repeat(4) { i ->
            val t = start + i * 1_000L
            backoff.refused(ScanLook(WifiSighting.GOOD, t), t)
        }
        assertEquals(8_000L, backoff.pauseMs())

        // Short absence (< 20 s) must NOT reset backoff.
        assertFalse(backoff.noteScan(ScanLook(WifiSighting.GONE, null), start + 19_000L))
        assertEquals(8_000L, backoff.pauseMs())

        // Absence >= 20 s resets backoff.
        assertTrue(backoff.noteScan(ScanLook(WifiSighting.GONE, null), start + 23_000L))
        assertEquals(4_000L, backoff.pauseMs())
        assertEquals(0, backoff.count())

        // Gap >= 20 s between good sightings also resets before counting the new refusal.
        repeat(4) { i ->
            val t = start + 100_000L + i * 1_000L
            backoff.refused(ScanLook(WifiSighting.GOOD, t), t)
        }
        assertEquals(8_000L, backoff.pauseMs())
        val afterCycle = start + 125_000L
        backoff.refused(ScanLook(WifiSighting.GOOD, afterCycle), afterCycle)
        assertEquals(1, backoff.count())
        assertEquals(4_000L, backoff.pauseMs())
    }

    @Test
    fun joinRefusalPolicy_ignoresCancelDuringFirstApprovalPrompt() {
        val timeout = JoinRefusalPolicy.timeoutForAttempt(everConnected = false, firstApproval = true)
        assertEquals(120_000, timeout)

        val awaiting = JoinRefusalPolicy.awaitingApproval(firstApproval = true, joinedBefore = false, approved = false)
        assertTrue(awaiting)

        val streak = JoinRefusalPolicy.earlyInARow(previous = 2, tookMs = 2_800L, timeoutMs = timeout, awaitingApproval = awaiting)
        assertEquals(0, streak)

        val refusal = JoinRefusalPolicy.classifyInitialRefusal(
            seenInScan = true,
            tookMs = 2_800L,
            timeoutMs = timeout,
            joinedBefore = false,
            earlyInARow = streak,
            awaitingApproval = awaiting,
        )
        assertEquals(JoinRefusalPolicy.InitialRefusal.CANCELLED_APPROVAL, refusal)
    }

    @Test
    fun joinRefusalPolicy_detectsStuckDashWhenAlreadyApprovedOrJoined() {
        val timeout = JoinRefusalPolicy.timeoutForAttempt(everConnected = false, firstApproval = false)
        assertEquals(45_000, timeout)
        assertEquals(10_000, JoinRefusalPolicy.timeoutForAttempt(everConnected = true, firstApproval = true))

        val streak = JoinRefusalPolicy.earlyInARow(previous = 2, tookMs = 4_000L, timeoutMs = timeout, awaitingApproval = false)
        assertEquals(3, streak)

        assertEquals(
            JoinRefusalPolicy.InitialRefusal.DASH_STUCK,
            JoinRefusalPolicy.classifyInitialRefusal(
                seenInScan = true,
                tookMs = 4_000L,
                timeoutMs = timeout,
                joinedBefore = false,
                earlyInARow = streak,
                awaitingApproval = false,
            ),
        )
        assertEquals(
            JoinRefusalPolicy.InitialRefusal.NOT_FOUND,
            JoinRefusalPolicy.classifyInitialRefusal(
                seenInScan = false,
                tookMs = 4_000L,
                timeoutMs = timeout,
                joinedBefore = false,
                earlyInARow = 0,
                awaitingApproval = true,
            ),
        )
        assertEquals(
            JoinRefusalPolicy.InitialRefusal.GONE_AFTER_JOIN,
            JoinRefusalPolicy.classifyInitialRefusal(
                seenInScan = false,
                tookMs = 4_000L,
                timeoutMs = timeout,
                joinedBefore = true,
                earlyInARow = 1,
                awaitingApproval = false,
            ),
        )
    }
}
