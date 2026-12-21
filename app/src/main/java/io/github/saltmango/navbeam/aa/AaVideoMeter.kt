package io.github.saltmango.navbeam.aa

import java.util.concurrent.atomic.AtomicLong

/**
 * Counts incoming Android Auto video access units and bytes across the process lifetime ([AaStats.unit]).
 */
object AaVideoMeter {
    val units = AtomicLong()
    val bytes = AtomicLong()
}
