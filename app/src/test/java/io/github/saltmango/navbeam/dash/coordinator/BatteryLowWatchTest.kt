package io.github.saltmango.navbeam.dash.coordinator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryLowWatchTest {

    @Test
    fun alertsOnceAtFifteenPercent_andRearmsOnlyAtTwentyPercent() {
        val watch = BatteryLowWatch()

        assertFalse(watch.offer(16, charging = false))
        assertTrue(watch.offer(15, charging = false))
        // Wobble below rearm threshold does not repeat the alert.
        assertFalse(watch.offer(14, charging = false))
        assertFalse(watch.offer(16, charging = false))
        assertFalse(watch.offer(19, charging = false))

        // Reaching 20% re-arms the watch for a subsequent fall.
        assertFalse(watch.offer(20, charging = false))
        assertTrue(watch.offer(15, charging = false))
    }

    @Test
    fun weakCharger_alertsWhenDroppingTwoPointsFromHighWaterMark() {
        val watch = BatteryLowWatch()

        assertFalse(watch.offer(15, charging = true))
        assertFalse(watch.drainingOnCharger)

        // Single-point gauge wobble does not trigger.
        assertFalse(watch.offer(14, charging = true))
        assertFalse(watch.drainingOnCharger)

        // Two-point drop while plugged in triggers weak-charger alert.
        assertTrue(watch.offer(13, charging = true))
        assertTrue(watch.drainingOnCharger)
        assertFalse(watch.offer(12, charging = true))

        // Rising two points clears draining state; re-arm still requires 20%.
        assertFalse(watch.offer(14, charging = true))
        assertFalse(watch.drainingOnCharger)
        assertFalse(watch.offer(12, charging = true)) // still suppressed until 20%

        assertFalse(watch.offer(20, charging = true))
        assertFalse(watch.drainingOnCharger)
        // Dropping from 20% to 15% while plugged in is already a 5-point fall -> alerts immediately.
        assertTrue(watch.offer(15, charging = true))
        assertTrue(watch.drainingOnCharger)
    }

    @Test
    fun unplugging_clearsWeakChargerTracking() {
        val watch = BatteryLowWatch()

        assertFalse(watch.offer(18, charging = true))
        assertFalse(watch.offer(16, charging = true))
        assertTrue(watch.drainingOnCharger)

        // Unplugging resets draining flag and triggers immediately if still <= 15%.
        assertTrue(watch.offer(14, charging = false))
        assertFalse(watch.drainingOnCharger)
    }

    @Test
    fun healthyChargerAndUnknownReadings_doNotAlert() {
        val watch = BatteryLowWatch()

        assertFalse(watch.offer(null, charging = false))
        assertFalse(watch.offer(-1, charging = false))
        assertFalse(watch.offer(10, charging = null))
        assertFalse(watch.offer(10, charging = true))
        assertFalse(watch.offer(12, charging = true))
        assertFalse(watch.offer(15, charging = true))
    }

    @Test
    fun alreadyTold_suppressesInitialLowAlertUntilRearmed() {
        val watch = BatteryLowWatch(alreadyTold = true)

        assertFalse(watch.offer(12, charging = false))
        assertFalse(watch.offer(19, charging = false))
        assertFalse(watch.offer(20, charging = false))
        assertTrue(watch.offer(15, charging = false))
    }
}
