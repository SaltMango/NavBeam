package io.github.saltmango.navbeam.aa

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Plays forwarded Android Auto audio streams on the phone's output (e.g. paired Bluetooth helmet)
 * with one dedicated queue + worker thread per [AaAudioFeed.Stream] so the AAP read loop never blocks.
 */
class AaAudioPlayer internal constructor(
    private val log: (String) -> Unit,
    private val speakerFor: (AaAudioFeed.Stream) -> PhoneSpeaker,
) {
    constructor(log: (String) -> Unit = {}) : this(log, ::audioTrackFor)

    internal interface PhoneSpeaker {
        fun play()
        fun write(data: ByteArray)
        fun pause()
        fun flush()
        fun stop()
        fun release()
        val routedDeviceType: Int?
    }

    private class Lane(
        val queue: AaAudioQueue,
        val speaker: PhoneSpeaker,
        @Volatile var running: Boolean = true,
    ) {
        lateinit var thread: Thread
    }

    private val lock = Any()
    private val lanes = HashMap<AaAudioFeed.Stream, Lane>()
    private var released = false

    /** Queues [pcm] for playback without blocking the caller. */
    fun play(pcm: AaAudioFeed.Pcm) {
        val lane = synchronized(lock) {
            if (released) null else lanes.getOrPut(pcm.stream) { newLane(pcm.stream) }
        } ?: return
        if (lane.running) lane.queue.offer(pcm.data)
    }

    fun release() {
        val all = synchronized(lock) {
            released = true
            lanes.values.toList().also { lanes.clear() }
        }
        for (lane in all) {
            lane.running = false
            lane.queue.clear()
            runCatching { lane.speaker.pause() }
            runCatching { lane.speaker.flush() }
        }
        for (lane in all) {
            lane.thread.join(JOIN_MS)
            if (lane.thread.isAlive) {
                log("audio: a lane did not end in $JOIN_MS ms; releasing on exit")
            }
        }
    }

    private fun newLane(stream: AaAudioFeed.Stream): Lane {
        val lane = Lane(AaAudioQueue(AaAudioQueue.maxBytesFor(stream)), speakerFor(stream))
        lane.thread = Thread({ pump(stream, lane) }, "aa-audio-${stream.name.lowercase()}").apply {
            isDaemon = true
            start()
        }
        log("audio: playing $stream on phone (${stream.sampleRate} Hz, ${stream.channels} ch)")
        return lane
    }

    private fun pump(stream: AaAudioFeed.Stream, lane: Lane) {
        try {
            var written = 0
            var playing = false
            var idlePolls = 0
            while (lane.running) {
                val chunk = lane.queue.take(if (playing) WAIT_MS else IDLE_WAIT_MS)
                if (chunk != null && lane.running) {
                    if (!playing) {
                        lane.speaker.play()
                        playing = true
                    }
                    idlePolls = 0
                    playChunk(stream, lane, chunk, ++written)
                } else if (playing && ++idlePolls >= IDLE_PAUSE_POLLS) {
                    // Pause the AudioTrack during extended silence so Android can release audio HAL / BT power.
                    lane.speaker.pause()
                    playing = false
                    idlePolls = 0
                }
            }
        } catch (e: IllegalStateException) {
            log("audio: speaker for $stream stopped: ${e.javaClass.simpleName}")
        } finally {
            runCatching { lane.speaker.stop() }
            runCatching { lane.speaker.release() }
        }
    }

    private fun playChunk(stream: AaAudioFeed.Stream, lane: Lane, chunk: ByteArray, written: Int) {
        lane.speaker.write(chunk)
        if (AaAudioRoute.checkNow(written) && AaAudioRoute.isTheLoop(lane.speaker.routedDeviceType)) {
            log("audio: $stream routed into Android Auto capture loopback; stopping phone playback")
            lane.running = false
            lane.queue.clear()
            lane.speaker.pause()
        }
    }

    private companion object {
        const val WAIT_MS = 200L
        const val IDLE_WAIT_MS = 2_000L
        const val IDLE_PAUSE_POLLS = 5
        const val JOIN_MS = 1_000L

        @SuppressLint("WrongConstant") // AaAudioRoute.usageOf returns AudioAttributes.USAGE_UNKNOWN (0)
        fun audioTrackFor(stream: AaAudioFeed.Stream): PhoneSpeaker {
            val media = stream == AaAudioFeed.Stream.MEDIA
            val attributes = AudioAttributes.Builder()
                .setUsage(AaAudioRoute.usageOf(stream))
                .setContentType(if (media) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SPEECH)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                .build()
            val mask = if (stream.channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val format = AudioFormat.Builder()
                .setSampleRate(stream.sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(mask)
                .build()
            val wanted = AaAudioQueue.maxBytesFor(stream) * 2
            val perfMode = if (media) AudioTrack.PERFORMANCE_MODE_NONE else AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(
                    maxOf(wanted, AudioTrack.getMinBufferSize(stream.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(perfMode)
                .build()
            return object : PhoneSpeaker {
                override fun play() = track.play()
                override fun write(data: ByteArray) { track.write(data, 0, data.size) }
                override fun pause() = track.pause()
                override fun flush() = track.flush()
                override fun stop() = track.stop()
                override fun release() = track.release()
                override val routedDeviceType: Int? get() = track.routedDevice?.type
            }
        }
    }
}
