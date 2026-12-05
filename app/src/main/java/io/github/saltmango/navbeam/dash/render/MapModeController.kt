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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MapModeController(
    private val navContext: NavigationModeContext,
    private val renderingContext: RenderingContext,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val timeSource: TimeSource = AndroidTimeSource,
) : NavigationModeController {

    private var streamJob: Job? = null

    override fun start(scope: CoroutineScope) {
        if (streamJob != null) return

        navContext.enterNavigation(projection = true)

        val initialDisp = renderingContext.getDisplayConfig()
        val quality = renderingContext.getStreamQuality()
        val targetBitrate = MotionProfileEvaluator.resolveBitrateBps(
            profile = MotionProfile.HIGHWAY,
            display = initialDisp,
            quality = quality,
            isTurnNear = false,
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
            var frameMs = initialDisp.frameDurationActiveMs.coerceIn(50L, 2000L)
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
                val sleepMs = nextFrameMs - timeSource.wallTimeMs()
                if (sleepMs > 1) {
                    delay(sleepMs)
                } else if (sleepMs < -frameMs) {
                    nextFrameMs = timeSource.wallTimeMs()
                }
            }
        }
    }

    override fun stop() {
        streamJob?.cancel()
        streamJob = null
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
