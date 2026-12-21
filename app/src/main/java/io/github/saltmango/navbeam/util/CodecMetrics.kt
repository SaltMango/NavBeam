package io.github.saltmango.navbeam.util

import android.media.MediaCodec
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Summarizes `MediaCodec.getMetrics()` into a single compact diagnostic line before releasing a codec,
 * bounded by [BoundedRelease] so a wedged driver never stalls teardown.
 */
object CodecMetrics {
    const val JOIN_MS = 300L
    const val THREAD_NAME = "CodecMetrics"

    private const val PREFIX = "android.media.mediacodec."
    private const val MAX_EXTRA = 8
    private const val MAX_VALUE = 40
    private const val US_PER_MS = 1000.0
    private val KNOWN = listOf(
        "codec", "mime", "mode", "encoder", "secure", "hardware", "width", "height", "rotation",
        "frame-rate", "bitrate_mode", "profile", "level", "errcode", "errstate",
    )
    private val LATENCY = listOf("latency.n", "latency.avg", "latency.min", "latency.max", "latency.unknown")
    private val EXTRA_WORDS = listOf("err", "drop", "count", "frames", "queue")

    fun line(role: String, name: String?, values: Map<String, Any?>): String {
        val short = values.mapKeys { it.key.removePrefix(PREFIX) }
        val shown = KNOWN.filter { it in short }.map { "$it=${text(short[it])}" }.toMutableList()
        val latency = LATENCY.filter { it in short }
        if (latency.isNotEmpty()) shown += "latency=" + latency.joinToString(" ") { latencyPart(it, short[it]) }
        val used = KNOWN.toSet() + LATENCY.toSet()
        val extra = short.keys.filter { it !in used && EXTRA_WORDS.any { w -> w in it.lowercase(Locale.ROOT) } }.sorted()
        shown += extra.take(MAX_EXTRA).map { "$it=${text(short[it])}" }
        val more = short.size - used.count { it in short } - extra.take(MAX_EXTRA).size
        if (more > 0) shown += "+$more keys"
        return "codec metrics ($role ${name ?: "?"}): " + if (shown.isEmpty()) "none" else shown.joinToString(" ")
    }

    private fun latencyPart(key: String, value: Any?): String {
        val label = key.removePrefix("latency.")
        val n = (value as? Number) ?: return "$label ${text(value)}"
        return if (label == "n" || label == "unknown") {
            "$label ${n.toLong()}"
        } else {
            "$label ${String.format(Locale.US, "%.1fms", n.toDouble() / US_PER_MS)}"
        }
    }

    private fun text(value: Any?): String = when (value) {
        null -> "-"
        is Double, is Float -> String.format(Locale.US, "%.2f", (value as Number).toDouble())
        is IntArray, is LongArray, is DoubleArray, is Array<*> -> "[…]"
        else -> value.toString().replace(Regex("\\s+"), "_").take(MAX_VALUE)
    }

    @Suppress("TooGenericExceptionCaught", "DEPRECATION")
    fun read(codec: MediaCodec): Map<String, Any?>? = try {
        val bundle = codec.metrics
        bundle.keySet().associateWith { bundle.get(it) }
    } catch (_: Exception) {
        null
    }

    fun logBounded(role: String, name: String?, codec: MediaCodec, log: (String) -> Unit) =
        logBounded(role, name, { read(codec) }, JOIN_MS, log)

    internal fun logBounded(role: String, name: String?, read: () -> Map<String, Any?>?, joinMs: Long, log: (String) -> Unit) {
        val gaveUp = AtomicBoolean(false)
        BoundedRelease.run(
            task = {
                val text = read()?.let { line(role, name, it) } ?: "codec metrics ($role ${name ?: "?"}): not available"
                log(if (gaveUp.get()) text + lateNote(joinMs) else text)
            },
            joinMs = joinMs,
            onStuck = {
                gaveUp.set(true)
                log("codec metrics ($role ${name ?: "?"}): no answer in $joinMs ms, given up")
            },
            threadName = THREAD_NAME,
        )
    }

    internal fun lateNote(joinMs: Long): String =
        " (late: after the $joinMs ms the end did not wait for; the codec may already have been released)"
}
