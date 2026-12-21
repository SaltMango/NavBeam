package io.github.saltmango.navbeam.aa

import java.util.Locale
import java.util.TreeMap

/**
 * Counts Android Auto session traffic before the decoder: messages by channel, H.264 access units and bytes,
 * keyframes, reassembly pieces, assembled and lost frames, video focus changes, sensor requests, read-thread
 * stall time, and decoder input-to-output latency. [windowLine] emits a single summary line per interval and resets
 * the window counters while preserving session totals.
 */
@Suppress("TooManyFunctions")
class AaStats(private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    data class Totals(
        val units: Long,
        val keyframes: Long,
        val assembled: Long,
        val lost: Long,
        val decoded: Long,
        val messages: Long,
        val focus: Long = 0,
        val sensor: Long = 0,
    )

    private class Counts {
        val byChannel = TreeMap<Int, Long>()
        var units = 0L
        var bytes = 0L
        var keyframes = 0L
        var pieces = 0L
        var assembled = 0L
        var lost = 0L
        var focus = 0L
        var sensor = 0L
        var decoded = 0L
        var decodeSumUs = 0L
        var decodeMaxUs = 0L
        var readHeldNs = 0L
        var readHeldMaxNs = 0L
    }

    private val lock = Any()
    private var window = Counts()
    private val total = Counts()
    private var windowStartMs = nowMs()

    private inline fun both(action: Counts.() -> Unit) = synchronized(lock) {
        window.action()
        total.action()
    }

    fun message(channel: Int) = both { byChannel.merge(channel, 1L, Long::plus) }

    /** Invoked synchronously on [unit] when an IDR keyframe arrives. */
    @Volatile var onKeyframe: (() -> Unit)? = null

    fun unit(bytes: Int, keyframe: Boolean) {
        if (keyframe) onKeyframe?.invoke()
        AaVideoMeter.units.incrementAndGet()
        AaVideoMeter.bytes.addAndGet(bytes.toLong())
        both {
            units++
            this.bytes += bytes
            if (keyframe) keyframes++
        }
    }

    fun piece() = both { pieces++ }

    fun assembled() = both { assembled++ }

    fun lost() = both { lost++ }

    fun focus() = both { focus++ }

    fun readHeld(heldNs: Long) = both {
        readHeldNs += heldNs
        readHeldMaxNs = maxOf(readHeldMaxNs, heldNs)
    }

    fun sensor() = both { sensor++ }

    fun decoded(latencyUs: Long) = both {
        decoded++
        decodeSumUs += latencyUs
        decodeMaxUs = maxOf(decodeMaxUs, latencyUs)
    }

    fun windowLine(): String = synchronized(lock) {
        val now = nowMs()
        val w = window
        val seconds = (now - windowStartMs) / MS_PER_S
        window = Counts()
        windowStartMs = now
        val channels = w.byChannel.entries.joinToString(" ") { (ch, n) -> "ch$ch=$n" }
        val decode = if (w.decoded == 0L) "-" else "${w.decodeSumUs / w.decoded / US_PER_MS}/${w.decodeMaxUs / US_PER_MS}ms"
        String.format(Locale.US, "aa-stats %.1fs: ", seconds) +
            "msgs=${w.byChannel.values.sum()} ($channels) nav=${w.byChannel[Channel.ID_NAV] ?: 0} " +
            "units=${w.units} bytes=${w.bytes / BYTES_PER_KB}KB key=${w.keyframes} pieces=${w.pieces} " +
            "assembled=${w.assembled} lost=${w.lost} focus=${w.focus} sensor=${w.sensor} decoded=${w.decoded} " +
            "decode=$decode readHeld=${ms(w.readHeldNs)}/${ms(w.readHeldMaxNs)}ms " +
            "| total units=${total.units} key=${total.keyframes} assembled=${total.assembled} " +
            "lost=${total.lost} decoded=${total.decoded}"
    }

    fun totals(): Totals = synchronized(lock) {
        Totals(
            units = total.units,
            keyframes = total.keyframes,
            assembled = total.assembled,
            lost = total.lost,
            decoded = total.decoded,
            messages = total.byChannel.values.sum(),
            focus = total.focus,
            sensor = total.sensor,
        )
    }

    fun messagesByChannel(): Map<Int, Long> = synchronized(lock) { TreeMap(total.byChannel) }

    companion object {
        private const val MS_PER_S = 1000.0
        private const val US_PER_MS = 1000
        private const val BYTES_PER_KB = 1024
        private const val NAL_TYPE_MASK = 0x1F
        private const val NAL_IDR = 5
        private const val NS_PER_MS = 1e6

        private fun ms(ns: Long) = String.format(Locale.US, "%.1f", ns / NS_PER_MS)

        /** Search past AUD, SPS, and PPS NAL units near the start of an access unit. */
        private const val IDR_SEARCH_BYTES = 512

        fun hasIdr(buffer: ByteArray, offset: Int, length: Int): Boolean {
            val end = minOf(offset + length, offset + IDR_SEARCH_BYTES, buffer.size) - 3
            var i = offset
            while (i < end) {
                if (buffer[i].toInt() == 0 && buffer[i + 1].toInt() == 0 && buffer[i + 2].toInt() == 1) {
                    if (buffer[i + 3].toInt() and NAL_TYPE_MASK == NAL_IDR) return true
                    i += 3
                } else {
                    i++
                }
            }
            return false
        }
    }
}

/** Counts every incoming AAP message by channel before forwarding to [next]. */
internal class AaStatsHandler(
    private val stats: AaStats,
    private val next: AapMessageHandler,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val verboseEnabled: () -> Boolean = { AaLog.LOG_VERBOSE },
    private val emitVerbose: (String) -> Unit = { AaLog.v(it) },
) : AapMessageHandler {
    private val video = VideoDetail()

    override fun handle(message: AapMessage) {
        stats.message(message.channel)
        if (!verboseEnabled()) {
            video.clear()
        } else if (message.channel == Channel.ID_VID) {
            video.add(message, nowMs())?.let(emitVerbose)
        } else {
            emitVerbose(
                String.format(
                    Locale.US,
                    "rx ch=%d type=%d flags=0x%02X size=%d",
                    message.channel,
                    message.type,
                    message.flags.toInt() and 0xFF,
                    message.size,
                ),
            )
        }
        next.handle(message)
    }
}

/** Aggregates per-second video packet stats when verbose logging is active. */
internal class VideoDetail {
    private var second = Long.MIN_VALUE
    private var messages = 0
    private var firsts = 0
    private var bytes = 0L
    private var biggest = 0
    private val types = TreeMap<Int, Int>()

    fun add(message: AapMessage, nowMs: Long): String? {
        val now = nowMs / MS_PER_S
        val ended = if (now != second && messages > 0) line() else null
        if (now != second) {
            clear()
            second = now
        }
        messages++
        bytes += message.size
        biggest = maxOf(biggest, message.size)
        if (message.flags.toInt() and FIRST_PIECE != 0) {
            firsts++
            types.merge(message.type, 1, Int::plus)
        }
        return ended
    }

    fun clear() {
        messages = 0
        firsts = 0
        bytes = 0L
        biggest = 0
        types.clear()
    }

    private fun line() = "rx video $messages msgs ($firsts first or whole, ${messages - firsts} continuation) " +
        "bytes=$bytes max=$biggest types=" + types.entries.joinToString(",") { (type, n) -> "$type:$n" }

    private companion object {
        const val MS_PER_S = 1000L
        const val FIRST_PIECE = 0x01
    }
}
