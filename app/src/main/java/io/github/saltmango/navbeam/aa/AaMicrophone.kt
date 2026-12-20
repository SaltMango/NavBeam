package io.github.saltmango.navbeam.aa

import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Audio capture abstraction for 16 kHz, 16-bit mono voice input (testable on the JVM). */
interface VoiceSource {
    /** Starts capturing; false if permission is missing or the microphone could not open. */
    fun open(): Boolean

    /** Reads samples into [into]; returns sample count, or a negative value when closed or failed. */
    fun read(into: ShortArray): Int

    fun close()
}

/**
 * Android Auto's microphone channel for Gemini / Assistant voice input.
 * Opens on `MICROPHONE_REQUEST(open=true)` and streams 20 ms 16 kHz mono PCM chunks until
 * Android Auto closes the channel or the session ends.
 */
internal class AaMicrophone(
    private val source: VoiceSource,
    private val send: (AapMessage) -> Unit,
    private val clockUs: () -> Long = { SystemClock.elapsedRealtimeNanos() / NS_PER_US },
    private val log: (String) -> Unit = {},
) {
    private val lock = Any()
    @Volatile private var pump: Thread? = null
    @Volatile private var closed = AtomicBoolean(true)

    /** Handles Android Auto's open/close request. True when the response should report success. */
    fun request(open: Boolean): Boolean {
        if (!open) {
            stop("Android Auto closed it")
            return true
        }
        return start()
    }

    private fun start(): Boolean = synchronized(lock) {
        if (pump != null) return true
        val opened = runCatching { source.open() }
            .onFailure { log("microphone: could not open: $it") }
            .getOrDefault(false)
        if (!opened) {
            log("microphone: could not open, refusing request")
            return false
        }
        log("microphone: open, $SAMPLE_RATE Hz mono to Android Auto")
        val once = AtomicBoolean(false)
        closed = once
        val listening = thread(start = false, name = "aa-mic", isDaemon = true) { pumpLoop(once) }
        pump = listening
        listening.start()
        true
    }

    /**
     * Stops listening cleanly without throwing if the calling thread was interrupted during shutdown,
     * closing the source if the pump read does not return within [STOP_WAIT_MS].
     */
    fun stop(reason: String) {
        val running: Thread
        val once: AtomicBoolean
        synchronized(lock) {
            running = pump ?: return
            once = closed
            pump = null
        }
        try {
            running.join(STOP_WAIT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (running.isAlive) closeOnce(once)
        log("microphone: closed ($reason)")
    }

    private fun closeOnce(once: AtomicBoolean) {
        if (once.compareAndSet(false, true)) runCatching { source.close() }
    }

    private fun pumpLoop(once: AtomicBoolean) {
        val me = Thread.currentThread()
        val buffer = ShortArray(CHUNK_SAMPLES)
        var chunks = 0
        try {
            var n = 0
            while (pump === me && n >= 0) {
                n = runCatching { source.read(buffer) }.getOrDefault(-1)
                if (n > 0 && pump === me) {
                    send(dataMessage(buffer, n, clockUs()))
                    chunks++
                }
            }
            if (n < 0) log("microphone: voice stopped ($n) after $chunks chunks")
        } finally {
            closeOnce(once)
            synchronized(lock) { if (pump === me) pump = null }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = SAMPLE_RATE / 50 // 20 ms at 16 kHz
        private const val NS_PER_US = 1_000L
        private const val STOP_WAIT_MS = 500L
        private const val TIME_BYTES = 8
        private const val MEDIA_FLAGS: Byte = 0x0b

        /** Encodes [count] 16-bit PCM [samples] with a big-endian microsecond timestamp for `Channel.ID_MIC`. */
        fun dataMessage(samples: ShortArray, count: Int, timestampUs: Long): AapMessage {
            val payload = MsgType.SIZE + TIME_BYTES + count * 2
            val total = AapMessage.HEADER_SIZE + payload
            val data = ByteArray(total)
            data[0] = Channel.ID_MIC.toByte()
            data[1] = MEDIA_FLAGS
            Utils.intToBytes(payload, 2, data)
            val body = ByteBuffer.wrap(data, AapMessage.HEADER_SIZE + MsgType.SIZE, TIME_BYTES + count * 2)
            body.order(ByteOrder.BIG_ENDIAN).putLong(timestampUs)
            body.order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) body.putShort(samples[i])
            return AapMessage(Channel.ID_MIC, MEDIA_FLAGS, 0, AapMessage.HEADER_SIZE + MsgType.SIZE, total, data)
        }
    }
}
