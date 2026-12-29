package io.github.saltmango.navbeam.dash.coordinator

/**
 * Decides when to emit a low-battery voice alert during an active dash session.
 *
 * Alerts once when the phone reaches [lowPct] (default 15 %) while discharging, or while plugged
 * into a weak charger whose level has dropped by at least [FALL_PCT] points from its high-water
 * mark. Re-arms only after the battery recovers to [rearmPct] (default 20 %) so gauge wobble or a
 * brief trickle charge does not repeat the alert.
 */
class BatteryLowWatch(
    private val lowPct: Int = LOW_PCT,
    private val rearmPct: Int = REARM_PCT,
    alreadyTold: Boolean = false,
) {
    private var told = alreadyTold
    private var cableMark: Int? = null
    private var draining = false

    /** True when the battery is plugged in yet losing charge by at least [FALL_PCT] points. */
    val drainingOnCharger: Boolean
        get() = draining

    /**
     * Feeds a sample of [batteryPct] (0..100, or null/negative if unknown) and [charging]
     * (null if unknown). Returns true once when a low-battery alert should be spoken.
     */
    fun offer(batteryPct: Int?, charging: Boolean?): Boolean {
        if (told && batteryPct != null && batteryPct >= rearmPct) {
            told = false
        }
        followCable(batteryPct, charging)
        val losing = (charging == false) || (charging == true && draining)
        val due = !told && batteryPct != null && batteryPct in 0..lowPct && losing
        if (due) {
            told = true
        }
        return due
    }

    private fun followCable(batteryPct: Int?, charging: Boolean?) {
        if (charging == false) {
            cableMark = null
            draining = false
            return
        }
        val level = batteryPct?.takeIf { it >= 0 } ?: return
        if (charging != true) return
        val mark = cableMark ?: level
        val flipped = if (draining) level >= mark + FALL_PCT else level <= mark - FALL_PCT
        if (flipped) draining = !draining
        cableMark = when {
            flipped -> level
            draining -> minOf(mark, level)
            else -> maxOf(mark, level)
        }
    }

    companion object {
        const val LOW_PCT = 15
        const val REARM_PCT = 20
        const val FALL_PCT = 2
        const val CHECK_INTERVAL_MS = 5_000L
    }
}
