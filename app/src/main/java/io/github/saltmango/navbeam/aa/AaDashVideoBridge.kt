package io.github.saltmango.navbeam.aa

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.link.DashState
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.dash.render.MotionProfileEvaluator
import io.github.saltmango.navbeam.dash.video.DashEncoder
import io.github.saltmango.navbeam.dash.video.DashH264RtpSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Streams composited Android Auto video from [AaGlCompositor] through [DashEncoder] and
 * [DashH264RtpSink] onto an active [DashSession] whenever both Android Auto and the bike Dash are
 * connected without Map Stream active.
 */
@Suppress("TooManyFunctions")
internal class AaDashVideoBridge(
    private val scope: CoroutineScope,
    private val compositor: AaGlCompositor,
    private val dashSession: DashSession,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val profileProvider: () -> DashProfile,
    private val configProvider: () -> AaSessionConfig,
    private val qualityProvider: () -> String,
    private val customBitrateProvider: (String) -> Int,
    private val customFpsProvider: (String) -> Int,
) {
    private val lock = Any()
    private var running = false
    private var generation = 0
    private var activeJob: Job? = null
    private var encoder: DashEncoder? = null
    private var useSoftwareEncoder = false
    private var loggedFirstFrame = false

    val isRunning: Boolean
        get() = synchronized(lock) { running }

    fun start() {
        val mine: Int
        synchronized(lock) {
            if (running) return
            running = true
            mine = ++generation
            useSoftwareEncoder = false
            loggedFirstFrame = false
        }

        val job = scope.launch(dispatchers.encoder) {
            try {
                val profile = profileProvider()
                val display = profile.display
                val cfg = configProvider()
                val quality = qualityProvider()
                val activeMs = MotionProfileEvaluator.resolveFrameDurationMs(
                    profile = MotionProfile.HIGHWAY,
                    display = display,
                    quality = quality,
                    isTurnNear = false,
                    thermalThrottled = false,
                    customFps = customFpsProvider,
                )
                val idleMs = MotionProfileEvaluator.resolveFrameDurationMs(
                    profile = MotionProfile.SLOW,
                    display = display,
                    quality = quality,
                    isTurnNear = false,
                    thermalThrottled = false,
                    customFps = customFpsProvider,
                ).coerceAtLeast(activeMs)
                val fps = (1000L / activeMs.coerceAtLeast(MIN_FRAME_MS)).toInt().coerceIn(1, MAX_FPS)
                val bitrateBps = MotionProfileEvaluator.resolveBitrateBps(
                    profile = MotionProfile.HIGHWAY,
                    display = display,
                    quality = quality,
                    isTurnNear = false,
                    thermalThrottled = false,
                    customBitrateKbps = customBitrateProvider,
                ).coerceAtLeast(MIN_BITRATE_BPS)

                compositor.setPace(activeMs, idleMs)
                compositor.setSource(AaVideo.WIDTH, AaVideo.HEIGHT)
                applyMapping(cfg, display)

                withContext(dispatchers.main) {
                    if (!isCurrent(mine)) return@withContext
                    if (dashSession.state.value == DashState.CONNECTED) {
                        dashSession.enterNavigation(projection = true)
                    }
                }

                val state = dashSession.state.first {
                    !isCurrent(mine) ||
                        it == DashState.PROJECTING ||
                        it == DashState.STREAMING ||
                        it == DashState.IDLE ||
                        it == DashState.ERROR
                }
                if (!isCurrent(mine) || (state != DashState.PROJECTING && state != DashState.STREAMING)) {
                    stop()
                    return@launch
                }

                if (state == DashState.PROJECTING) {
                    withContext(dispatchers.main) {
                        dashSession.startStreaming()
                    }
                }

                if (!isCurrent(mine)) return@launch
                rebuildEncoder(mine, display, fps, bitrateBps, forceSoftware = false)
                AppLog.i(TAG) {
                    "AA -> Dash projection started (${display.width}x${display.height}, ${fps}fps, ${bitrateBps / 1000}kbps, quality=$quality)"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed to start AA -> Dash video bridge", e)
                stop()
            }
        }

        synchronized(lock) {
            if (generation == mine && running) {
                activeJob = job
            } else {
                job.cancel()
            }
        }
    }

    /** Applies live framing changes (`navFit`, `marginsMode`) while streaming to Dash. */
    fun updateConfig(cfg: AaSessionConfig) {
        if (!isRunning) return
        applyMapping(cfg, profileProvider().display)
    }

    /** Stops encoding, detaches GL output cleanly before releasing MediaCodec, and ends Dash projection. */
    fun stop() {
        val jobToCancel: Job?
        val encToRelease: DashEncoder?
        synchronized(lock) {
            if (!running && activeJob == null && encoder == null) return
            running = false
            generation++
            jobToCancel = activeJob
            activeJob = null
            encToRelease = encoder
            encoder = null
        }
        jobToCancel?.cancel()

        compositor.clearOutput {
            runCatching { encToRelease?.release() }
        }

        val currentDashState = dashSession.state.value
        if (currentDashState == DashState.PROJECTING || currentDashState == DashState.STREAMING) {
            scope.launch(dispatchers.main) {
                dashSession.stopNavigation()
            }
        }
        AppLog.i(TAG) { "AA -> Dash projection stopped" }
    }

    private fun applyMapping(cfg: AaSessionConfig, display: DisplayConfig) {
        val content = cfg.toMargins().contentRect(AaVideo.WIDTH, AaVideo.HEIGHT)
        val mapping = DashFrameFit.mappingOf(cfg.navFit, content, display.width, display.height)
        compositor.setMapping(mapping)
    }

    private fun rebuildEncoder(
        mine: Int,
        display: DisplayConfig,
        fps: Int,
        bitrateBps: Int,
        forceSoftware: Boolean,
    ) {
        val rtpSink = DashH264RtpSink(
            maxPayloadBytes = display.rtpMaxPayloadBytes,
            payloadType = display.rtpPayloadType,
            prependSpsPpsToIdr = display.prependSpsPpsToIdr,
            forceSpsBaseline = display.forceSpsBaseline,
            dropSeiAndAud = display.dropSeiAndAud,
            h264Level = display.h264Level,
            sendRtp = { buf, len -> dashSession.sendRtp(buf, len) },
            onSpsProfileMismatch = {
                scope.launch(dispatchers.encoder) {
                    if (isCurrent(mine) && !useSoftwareEncoder) {
                        useSoftwareEncoder = true
                        AppLog.w(TAG, "SPS profile mismatch — falling back to software encoder for AA -> Dash")
                        rebuildEncoder(mine, display, fps, bitrateBps, forceSoftware = true)
                    }
                }
            },
        )

        var ptsCursorMs = 0L
        val emitFrame: (ByteArray, Boolean, Long) -> Unit = { annexB, isKey, ptsMs ->
            if (isCurrent(mine)) {
                ptsCursorMs = maxOf(ptsCursorMs + 1L, ptsMs)
                rtpSink.emit(annexB, ptsCursorMs)
                if (!loggedFirstFrame) {
                    loggedFirstFrame = true
                    AppLog.i(TAG) { "First AA video frame encoded for Dash (key=$isKey, ${annexB.size}B)" }
                }
            }
        }

        val newEncoder = DashEncoder(
            onEncodedData = { annexB, isKey -> emitFrame(annexB, isKey, ptsCursorMs + 1L) },
            forceSoftware = forceSoftware,
            width = display.width,
            height = display.height,
            fps = fps,
            initialBitrate = bitrateBps,
            h264Level = display.h264Level,
            onEncodedDataWithPts = emitFrame,
        )
        newEncoder.prepare()

        val encSurface = checkNotNull(newEncoder.inputSurfaceOrNull()) {
            "DashEncoder did not allocate an input Surface"
        }

        val prevEncoder: DashEncoder?
        synchronized(lock) {
            if (!isCurrent(mine)) {
                newEncoder.release()
                return
            }
            prevEncoder = encoder
            encoder = newEncoder
        }

        compositor.setOutput(encSurface, display.width, display.height)
        if (prevEncoder != null) {
            runCatching { prevEncoder.release() }
        }
    }

    private fun isCurrent(mine: Int): Boolean = synchronized(lock) { running && generation == mine }

    private companion object {
        const val TAG = "AaDashVideoBridge"
        const val MIN_FRAME_MS = 50L
        const val MAX_FPS = 20
        const val MIN_BITRATE_BPS = 50_000
    }
}
