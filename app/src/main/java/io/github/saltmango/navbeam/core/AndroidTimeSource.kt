package io.github.saltmango.navbeam.core

import android.os.SystemClock

/** Production [TimeSource] backed by system wall clock and [SystemClock.elapsedRealtimeNanos]. */
object AndroidTimeSource : TimeSource {
    override fun wallTimeMs(): Long = System.currentTimeMillis()
    override fun monotonicNanos(): Long = SystemClock.elapsedRealtimeNanos()
}
