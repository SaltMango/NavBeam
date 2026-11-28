package io.github.saltmango.navbeam.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Injectable coroutine dispatchers for the NavBeam pipeline and I/O layers.
 *
 * Single-threaded pipeline dispatchers (`location`, `rendering`, `encoder`) use
 * `Dispatchers.Default.limitedParallelism(1)` to serialize per-domain state without
 * spawning permanent OS threads, while [networking] and [io] use [Dispatchers.IO]
 * for blocking socket/disk calls.
 */
interface AppDispatchers {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val location: CoroutineDispatcher
    val rendering: CoroutineDispatcher
    val encoder: CoroutineDispatcher
    val networking: CoroutineDispatcher

    companion object : AppDispatchers {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
        override val location: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
        override val rendering: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
        override val encoder: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
        override val networking: CoroutineDispatcher = Dispatchers.IO
    }
}
