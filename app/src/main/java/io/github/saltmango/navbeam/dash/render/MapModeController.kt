package io.github.saltmango.navbeam.dash.render

import io.github.saltmango.navbeam.core.AndroidTimeSource
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MotionProfile
import io.github.saltmango.navbeam.core.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MapModeController(
    private val navContext: NavigationModeContext,
    private val renderingContext: RenderingContext,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
) : NavigationModeController {

    private var streamJob: Job? = null
    private val wakeupChannel = Channel<Unit>(Channel.CONFLATED)

    /**
     * Wakes the sleeping frame loop early so user/joystick camera input or a higher-FPS
     * motion profile transition renders immediately instead of waiting for the old sleep window.
     */
    fun requestImmediateFrame() {
        wakeupChannel.trySend(Unit)
    }

    override fun start(scope: CoroutineScope) {
        if (streamJob != null) return

        while (wakeupChannel.tryReceive().isSuccess) {
            // Drain any stale wakeup signal from before the stream started.
        }
        navContext.enterNavigation(projection = true)

        val initialDisp = renderingContext.getDisplayConfig()
        val quality = renderingContext.getStreamQuality()
        val initialProfile = renderingContext.currentMotionProfile().let {
            if (it == MotionProfile.DISCONNECTED) MotionProfile.HIGHWAY else it
        }
        val targetBitrate = MotionProfileEvaluator.resolveBitrateBps(
            profile = initialProfile,
            display = initialDisp,
            quality = quality,
            isTurnNear = renderingContext.isTurnNear(),
            thermalThrottled = renderingContext.isThermalThrottled(),
            customBitrateKbps = renderingContext::getCustomBitrate,
        )

        streamJob = scope.launch(dispatchers.rendering) {
            try {
                renderingContext.startStreamPipeline(targetBitrate, renderingContext.useSoftwareEncoder())
            } catch (e: Exception) {
                AppLog.e("MapModeController", "Failed to start streaming pipeline", e)
                navContext.stopNavigation()
                return@launch
            }

            renderingContext.startMediaForwarding()

            var lastPrefetch = 0L
            var frameMs = MotionProfileEvaluator.resolveFrameDurationMs(
                profile = initialProfile,
                display = initialDisp,
                quality = quality,
                isTurnNear = renderingContext.isTurnNear(),
                thermalThrottled = renderingContext.isThermalThrottled(),
                customFps = renderingContext::getCustomFps,
            )
            var nextFrameMs = timeSource.wallTimeMs()

            while (isActive && renderingContext.isStreamingActive()) {
                try {
                    renderingContext.renderAndSubmitFrame()

                    val disp = renderingContext.getDisplayConfig()
                    val currentProfileVal = renderingContext.currentMotionProfile()
                    val currentQuality = renderingContext.getStreamQuality()
                    frameMs = MotionProfileEvaluator.resolveFrameDurationMs(
                        profile = currentProfileVal,
                        display = disp,
                        quality = currentQuality,
                        isTurnNear = renderingContext.isTurnNear(),
                        thermalThrottled = renderingContext.isThermalThrottled(),
                        customFps = renderingContext::getCustomFps,
                    )
                    renderingContext.setFrameDuration(frameMs)

                    val sendNow = timeSource.wallTimeMs()
                    if (sendNow - lastPrefetch > 20_000) {
                        lastPrefetch = sendNow
                        if (renderingContext.currentMotionProfile() != MotionProfile.DISCONNECTED) {
                            renderingContext.prefetch(0.0, 0.0)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e("MapModeController", "Frame loop error", e)
                }

                nextFrameMs += frameMs
                val nowAfterDraw = timeSource.wallTimeMs()
                val sleepMs = nextFrameMs - nowAfterDraw
                if (sleepMs > 1) {
                    val wokenEarly = withTimeoutOrNull(sleepMs) { wakeupChannel.receive() } != null
                    if (wokenEarly) {
                        nextFrameMs = timeSource.wallTimeMs()
                    }
                } else if (sleepMs < -frameMs) {
                    nextFrameMs = nowAfterDraw
                }
            }
        }
    }

    override fun stop() {
        streamJob?.cancel()
        streamJob = null
        while (wakeupChannel.tryReceive().isSuccess) {
            // Clear pending wakeup tokens on stop.
        }
        renderingContext.stopStreamPipeline()
        navContext.stopNavigation()
    }

    override fun onLocationUpdated(lat: Double, lng: Double) {
        renderingContext.prefetch(lat, lng)
    }

    override fun onRouteUpdated(geometry: List<GeoPoint>) {
        renderingContext.prefetchRoute(geometry)
    }

    override fun onDestinationUpdated(lat: Double, lng: Double) {
        renderingContext.prefetch(lat, lng)
    }
}
