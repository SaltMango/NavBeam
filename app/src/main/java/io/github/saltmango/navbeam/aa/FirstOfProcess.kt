package io.github.saltmango.navbeam.aa

import java.util.concurrent.atomic.AtomicBoolean

/** True once: the first [take] in this process, false after. */
internal class FirstOfProcess {
    private val taken = AtomicBoolean(false)

    fun take(): Boolean = taken.compareAndSet(false, true)

    companion object {
        /** The first projection of this process (used for quick unresponsive detection after a killed process). */
        val projection = FirstOfProcess()
    }
}
