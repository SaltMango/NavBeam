package io.github.saltmango.navbeam.dash.video

import java.util.concurrent.locks.LockSupport

/**
 * Shared Annex-B H.264 -> Baseline/Level normalization -> RTP packetizer -> paced [sendRtp] sink
 * reused by both Map Stream ([H264FrameStreamer]) and Android Auto projection.
 */
class DashH264RtpSink(
    maxPayloadBytes: Int,
    payloadType: Int,
    prependSpsPpsToIdr: Boolean,
    forceSpsBaseline: Boolean,
    dropSeiAndAud: Boolean,
    h264Level: String,
    private val sendRtp: (ByteArray, Int) -> Unit,
    private val onSpsProfileMismatch: () -> Unit = {},
    private val interPacketPaceNanos: Long = DEFAULT_INTER_PACKET_PACE_NANOS,
    private val paceAfterPackets: Int = DEFAULT_PACE_AFTER_PACKETS,
    private val wallTimeMs: () -> Long = System::currentTimeMillis,
    private val onPacketSent: ((durationMs: Long, bytes: Int) -> Unit)? = null,
) {
    private val lock = Any()
    private var currentPacketPtsMs = 0L
    private var framePacketCount = 0

    private val packetizer = RtpPacketizer(
        maxPayload = maxPayloadBytes,
        payloadType = payloadType,
    ) { buf, len ->
        if (framePacketCount >= paceAfterPackets && interPacketPaceNanos > 0L) {
            LockSupport.parkNanos(interPacketPaceNanos)
        }
        framePacketCount++
        val startMs = if (onPacketSent != null) wallTimeMs() else 0L
        sendRtp(buf, len)
        if (onPacketSent != null) {
            onPacketSent.invoke(wallTimeMs() - startMs, len)
        }
    }

    private val nalProcessor = NalProcessor(
        onSpsProfileMismatch = onSpsProfileMismatch,
        prependSpsPpsToIdr = prependSpsPpsToIdr,
        forceSpsBaseline = forceSpsBaseline,
        dropSeiAndAud = dropSeiAndAud,
        h264LevelIdc = NalProcessor.levelIdcFromString(h264Level),
        onNalSlice = { buf, off, len, _ ->
            packetizer.packetize(buf, off, len, endOfAU = true, wallClockMs = currentPacketPtsMs)
        },
        onNal = { _, _ -> },
    )

    /** Normalizes and packetizes a single Annex-B encoded frame stamped at [ptsMs]. */
    fun emit(annexB: ByteArray, ptsMs: Long) {
        synchronized(lock) {
            currentPacketPtsMs = ptsMs
            framePacketCount = 0
            nalProcessor.process(annexB)
        }
    }

    companion object {
        const val DEFAULT_INTER_PACKET_PACE_NANOS = 1_500_000L
        const val DEFAULT_PACE_AFTER_PACKETS = 1
    }
}
