package io.github.saltmango.navbeam.util

/**
 * Runs a blocking cleanup call (such as releasing a hardware codec) on a daemon thread and waits at most [joinMs].
 *
 * A `MediaCodec` whose driver hangs will never return from `stop()` or `release()`; running it directly on the session
 * thread would stall session teardown permanently. Bounded waiting lets the caller move on after [joinMs] while
 * invoking [onStuck].
 */
object BoundedRelease {
    /** Maximum wait when releasing a video decoder: normal releases complete in tens of milliseconds. */
    const val RELEASE_JOIN_MS = 1_500L

    const val THREAD_NAME = "AaDecoderRelease"
    private const val NANOS_PER_MS = 1_000_000L

    /**
     * Runs [task] on a daemon thread named [threadName] and waits up to [joinMs] for it.
     * Returns `true` if [task] finished without throwing, or `false` if it threw or exceeded [joinMs] (calling [onStuck] once).
     * Any interrupt on the caller thread is preserved without cutting the wait short.
     */
    @Suppress("TooGenericExceptionCaught")
    fun run(task: () -> Unit, joinMs: Long, onStuck: () -> Unit, threadName: String = THREAD_NAME): Boolean {
        var threw = false
        val thread = Thread({
            try {
                task()
            } catch (_: Throwable) {
                threw = true
            }
        }, threadName).apply {
            isDaemon = true
            start()
        }
        var interrupted = false
        val deadline = System.nanoTime() + joinMs * NANOS_PER_MS
        while (thread.isAlive) {
            val left = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (left <= 0) break
            try {
                thread.join(left)
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
        if (thread.isAlive) {
            onStuck()
            return false
        }
        return !threw
    }
}
