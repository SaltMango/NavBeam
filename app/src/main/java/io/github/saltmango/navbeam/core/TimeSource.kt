package io.github.saltmango.navbeam.core

/**
 * Abstracts wall-clock and monotonic elapsed time so pure-Kotlin engines and controllers
 * remain deterministic under unit tests.
 */
interface TimeSource {
    fun wallTimeMs(): Long
    fun monotonicNanos(): Long
}
