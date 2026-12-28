package io.github.saltmango.navbeam.dash.video

import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.TimeSource
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hardware-first H.264 video streamer fed purely from [StreamerConfig].
 * Zero global profile reads inside the encoding/RTP hot path.
 */
class H264FrameStreamer(
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
    private val interPacketPaceNanos: Long = DEFAULT_INTER_PACKET_PACE_NANOS,
    private val encoderFactory: (((ByteArray, Boolean) -> Unit, Boolean) -> EncoderWrapper)? = null,
    private val stallThrottle: OutputStallWatchdog.Throttle = OutputStallWatchdog.Throttle.SHARED,
) : FrameStreamer {

    companion object {
        private const val TAG = "H264FrameStreamer"
        private const val DEFAULT_INTER_PACKET_PACE_NANOS = 1_500_000L
        private const val PACE_AFTER_PACKETS = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.encoder)
    private val emitLock = Any()
    private val keyframeCap = KeyframeCap()
    private val transitions = TransitionGuard(safetyAsks = true)
    private val stallWatchdog = OutputStallWatchdog(
        clockMs = { timeSource.monotonicNanos() / 1_000_000L },
        throttle = stallThrottle,
    )

    private var session: DashSession? = null
    private var encoder: EncoderWrapper? = null
    private var config: StreamerConfig? = null
    private var failureListener: StreamFailureListener? = null
    private var startWaitJob: Job? = null
    private var watchdogJob: Job? = null
    private var hasOpenedEncoder = false

    private var useSoftwareEncoder = false
    private var videoPtsMs = 0L
    private var frameDurationMs = 0L

    @Volatile private var encoderGeneration = 0
    @Volatile private var encoderTimeSum = 0L
    @Volatile private var encoderTimeCount = 0
    @Volatile private var encoderSkippedCount = 0
    @Volatile private var rtpLatencySum = 0L
    @Volatile private var rtpLatencyCount = 0
    @Volatile private var failures = 0
    @Volatile private var loggedFirstFrame = false
    @Volatile private var totalBytesSent = 0L

    override suspend fun start(config: StreamerConfig) = withContext(dispatchers.encoder) {
        startWaitJob?.cancel()
        watchdogJob?.cancel()
        this@H264FrameStreamer.config = config
        this@H264FrameStreamer.session = config.session
        this@H264FrameStreamer.frameDurationMs = config.initialFrameDurationMs
        this@H264FrameStreamer.useSoftwareEncoder = config.forceSoftware
        this@H264FrameStreamer.failures = 0
        this@H264FrameStreamer.loggedFirstFrame = false
        this@H264FrameStreamer.videoPtsMs = 0L
        this@H264FrameStreamer.totalBytesSent = 0L
        this@H264FrameStreamer.hasOpenedEncoder = false
        stallWatchdog.reset()

        rebuildEncoder(config.forceSoftware, openingKind = TransitionKind.OPENING)
        startWatchdog(config.session)

        startWaitJob = scope.launch {
            if (config.session.state.value != DashState.IDLE) {
                config.session.state.first {
                    it == DashState.PROJECTING || it == DashState.STREAMING
                }
            }
            config.session.startStreaming()
            config.session.updateNowPlaying(null, "", "")
        }
        Unit
    }

    override suspend fun submitFrame(bitmap: Bitmap) {
        submitDraw { canvas -> canvas.drawBitmap(bitmap, 0f, 0f, null) }
    }

    override suspend fun submitDraw(drawBlock: (Canvas) -> Unit) {
        withContext(dispatchers.encoder) {
            val enc = encoder
            if (enc != null) {
                try {
                    stallWatchdog.frameProduced()
                    enc.tickTransitions()
                    val start = timeSource.wallTimeMs()
                    enc.renderFrame(drawBlock)
                    enc.drain()
                    val duration = timeSource.wallTimeMs() - start
                    encoderTimeSum += duration
                    encoderTimeCount++
                    videoPtsMs += frameDurationMs
                } catch (e: Exception) {
                    failures++
                    AppLog.e(TAG, "Frame render/encode failed (failure $failures/3)", e)
                    if (failures >= 3) {
                        AppLog.e(TAG, "Persistent encoding failures — aborting stream", e)
                        watchdogJob?.cancel()
                        watchdogJob = null
                        failureListener?.onStreamingFailed(e)
                    } else {
                        rebuildEncoder(useSoftwareEncoder, openingKind = TransitionKind.RECONNECTION)
                    }
                }
            } else {
                encoderSkippedCount++
            }
        }
    }

    override fun setFrameDuration(durationMs: Long) {
        scope.launch {
            frameDurationMs = durationMs
        }
    }

    override fun stop() {
        startWaitJob?.cancel()
        startWaitJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        stallWatchdog.reset()
        encoderGeneration++
        scope.launch {
            runCatching { encoder?.release() }
            encoder = null
            session = null
            config = null
        }
    }

    override fun updateBitrate(bitrate: Int) {
        scope.launch {
            encoder?.requestBitrate(bitrate)
        }
    }

    override fun setFailureListener(listener: StreamFailureListener) {
        this.failureListener = listener
    }

    override fun getMetrics(): StreamerMetrics = StreamerMetrics(
        encoderTimeSum = encoderTimeSum,
        encoderTimeCount = encoderTimeCount,
        encoderSkippedCount = encoderSkippedCount,
        rtpLatencySum = rtpLatencySum,
        rtpLatencyCount = rtpLatencyCount,
        totalBytesSent = totalBytesSent,
        encoderMode = if (useSoftwareEncoder) "Software" else "Hardware"
    )

    override fun isRunning(): Boolean = config != null

    /** Runs off the encoder dispatcher so a blocked send cannot starve stall detection. */
    private fun startWatchdog(activeSession: DashSession) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch(dispatchers.default) {
            while (config != null) {
                kotlinx.coroutines.delay(OutputStallWatchdog.TICK_MS)
                val stalledMs = stallWatchdog.check(activeSession.heardAgoMs())
                if (stalledMs != null) {
                    activeSession.reportOutputStall(stalledMs)
                    break
                }
                if (!stallWatchdog.isSendInFlight()) {
                    encoder?.tickTransitions()
                }
            }
        }
    }

    private fun rebuildEncoder(forceSoftware: Boolean, openingKind: TransitionKind) {
        val gen = ++encoderGeneration
        val oldEncoder = encoder
        encoder = null
        try {
            oldEncoder?.release()

            val cfg = config ?: throw IllegalStateException("StreamerConfig missing")
            require(cfg.width > 0 && cfg.height > 0) {
                "StreamerConfig requires positive dimensions (got ${cfg.width}x${cfg.height})"
            }
            if (hasOpenedEncoder) {
                keyframeCap.startRamp()
            }

            val rtpSink = DashH264RtpSink(
                maxPayloadBytes = cfg.rtpMaxPayloadBytes,
                payloadType = cfg.rtpPayloadType,
                prependSpsPpsToIdr = cfg.prependSpsPpsToIdr,
                forceSpsBaseline = cfg.forceSpsBaseline,
                dropSeiAndAud = cfg.dropSeiAndAud,
                h264Level = cfg.h264Level,
                sendRtp = { buf, len -> session?.sendRtp(buf, len) },
                onSpsProfileMismatch = {
                    scope.launch {
                        if (gen == encoderGeneration && !useSoftwareEncoder) {
                            useSoftwareEncoder = true
                            AppLog.w(TAG, "SPS profile mismatch detected — switching to software encoder fallback")
                            rebuildEncoder(true, openingKind = TransitionKind.RECONNECTION)
                        }
                    }
                },
                interPacketPaceNanos = interPacketPaceNanos,
                paceAfterPackets = PACE_AFTER_PACKETS,
                wallTimeMs = timeSource::wallTimeMs,
                onPacketSent = { rtpDuration, len ->
                    rtpLatencySum += rtpDuration
                    rtpLatencyCount++
                    totalBytesSent += len
                },
            )

            val emitFrame: (ByteArray, Boolean, Long) -> Unit = { annexB, isKey, ptsMs ->
                if (gen == encoderGeneration) {
                    synchronized(emitLock) {
                        if (gen == encoderGeneration) {
                            stallWatchdog.sendStarted()
                            try {
                                rtpSink.emit(annexB, ptsMs)
                            } finally {
                                stallWatchdog.sendFinished()
                            }
                            if (!loggedFirstFrame) {
                                loggedFirstFrame = true
                                AppLog.diag("stream", "first video frame sent (key=$isKey, ${annexB.size}B)")
                            }
                        }
                    }
                }
            }

            val onEncodedFallback: (ByteArray, Boolean) -> Unit = { annexB, isKey ->
                emitFrame(annexB, isKey, videoPtsMs)
            }

            val activeFps = (1000L / cfg.initialFrameDurationMs.coerceAtLeast(50L)).toInt().coerceIn(1, 20)

            val enc = encoderFactory?.invoke(onEncodedFallback, forceSoftware) ?: DashEncoder(
                onEncodedData = onEncodedFallback,
                forceSoftware = forceSoftware,
                width = cfg.width,
                height = cfg.height,
                fps = activeFps,
                initialBitrate = cfg.initialBitrate,
                h264Level = cfg.h264Level,
                onEncodedDataWithPts = emitFrame,
                keyframeCap = keyframeCap,
                transitions = transitions,
                openingKind = openingKind,
                clockMs = { timeSource.monotonicNanos() / 1_000_000L },
            )
            encoder = enc.also {
                it.prepare()
                hasOpenedEncoder = true
                if (it.isSoftware()) {
                    useSoftwareEncoder = true
                }
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "rebuildEncoder failed", e)
            failureListener?.onStreamingFailed(e)
        }
    }
}
