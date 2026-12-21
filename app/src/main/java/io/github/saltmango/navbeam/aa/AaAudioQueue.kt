package io.github.saltmango.navbeam.aa

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Bounded non-blocking producer queue between Android Auto's read loop and an audio playback thread.
 * Drops the oldest chunks when total buffered bytes exceed [maxBytes] (always keeping at least one chunk).
 */
class AaAudioQueue(private val maxBytes: Int) {
    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()
    private val chunks = ArrayDeque<ByteArray>()
    private var bytes = 0

    @Volatile var dropped = 0
        private set

    fun offer(chunk: ByteArray) = lock.withLock {
        chunks.addLast(chunk)
        bytes += chunk.size
        while (bytes > maxBytes && chunks.size > 1) {
            bytes -= chunks.removeFirst().size
            dropped++
        }
        arrived.signal()
    }

    fun take(timeoutMs: Long): ByteArray? = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (chunks.isEmpty() && left > 0) left = arrived.awaitNanos(left)
        chunks.removeFirstOrNull()?.also { bytes -= it.size }
    }

    fun clear() = lock.withLock {
        chunks.clear()
        bytes = 0
        arrived.signalAll()
    }

    companion object {
        /** 200 ms buffer cap for [stream]. */
        fun maxBytesFor(stream: AaAudioFeed.Stream): Int = stream.sampleRate * stream.frameBytes / 5
    }
}
