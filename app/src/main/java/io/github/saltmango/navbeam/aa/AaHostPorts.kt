package io.github.saltmango.navbeam.aa

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** High-level lifecycle state of the Android Auto head-unit receiver. */
enum class AaConnectionState {
    IDLE,
    WAITING_FOR_SERVER,
    CONNECTING,
    CONNECTED,
    PROJECTING,
    ERROR,
}

/** Where Android Auto places the app-icon dock (bottom taskbar vs right vertical rail). */
enum class AaIconBarPosition(val label: String) {
    BOTTOM("Bottom"),
    RIGHT("Right"),
}

/** Configuration snapshot passed to [AaController.start]. */
data class AaSessionConfig(
    val host: String = "127.0.0.1",
    val port: Int = 5277,
    val density: Int = 160,
    val motorcycle: Boolean = true,
    val navChannel: Boolean = true,
    val mediaChannel: Boolean = true,
    val phoneChannel: Boolean = true,
    val dashMask: Boolean = true,
    val touchEnabled: Boolean = false,
    val marginsMode: String = "NONE",
    val iconBarPosition: AaIconBarPosition = AaIconBarPosition.BOTTOM,
    val audioForwarding: Boolean = false,
    val geminiMic: Boolean = false,
    val fitScalePercent: Int = 100,
    val fitOffsetX: Int = 0,
    val fitOffsetY: Int = 0,
) {
    /** Computes [AaMargins] advertised to Android Auto from [marginsMode]. */
    fun toMargins(): AaMargins = when (marginsMode) {
        "CIRCLE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 526, 300)
        "WIDE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 16, 9)
        "SQUARE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 1, 1)
        else -> AaMargins.NONE
    }
}

/** Live navigation guidance update emitted by Android Auto's navigation status channel. */
data class AaNavUpdate(
    val maneuverCode: Int,
    val distanceMeters: Int,
    val distanceUnit: Int,
    val roadName: String?,
)

/** Now-playing track metadata emitted by Android Auto's media playback channel. */
data class AaMediaUpdate(
    val title: String?,
    val album: String,
    val artist: String,
)

/** Incoming/active call metadata emitted by Android Auto's phone status channel. */
data class AaCallUpdate(
    val callerName: String?,
    val incoming: Boolean,
)

/** Logger abstraction so the `aa` package has zero direct dependency on app singletons. */
interface AaLogger {
    fun d(tag: String, message: String)
    fun i(tag: String, message: String)
    fun w(tag: String, message: String, error: Throwable? = null)
    fun e(tag: String, message: String, error: Throwable? = null)
}

/** Settings source read when starting a new Android Auto session. */
interface AaSettingsPort {
    fun loadConfig(): AaSessionConfig
}

/** Sink receiving turn-by-turn guidance from Android Auto. */
interface AaNavSink {
    fun onNavigationUpdate(update: AaNavUpdate)
    fun onNavigationStopped()
}

/** Sink receiving now-playing metadata from Android Auto. */
interface AaMediaSink {
    fun onNowPlaying(update: AaMediaUpdate)
}

/** Sink receiving call notifications from Android Auto. */
interface AaCallSink {
    fun onCallUpdate(update: AaCallUpdate)
}

/** Sink receiving raw H.264/video frames decoded from the AAP video channel. */
interface AaVideoOutputSink {
    fun onVideoStarted(width: Int, height: Int)
    fun onVideoStopped()
}

/** Aggregates all host dependencies required by [AaController]. */
data class AaHostPorts(
    val logger: AaLogger,
    val settings: AaSettingsPort,
    val navSink: AaNavSink,
    val mediaSink: AaMediaSink,
    val callSink: AaCallSink,
    val videoSink: AaVideoOutputSink,
)

/** Info about the installed Android Auto (`com.google.android.projection.gearhead`) package. */
data class AaPackageStatus(
    val installed: Boolean,
    val versionName: String? = null,
) {
    companion object {
        const val GEARHEAD_PACKAGE = "com.google.android.projection.gearhead"

        fun inspect(context: Context): AaPackageStatus = runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(GEARHEAD_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(GEARHEAD_PACKAGE, 0)
            }
            AaPackageStatus(installed = true, versionName = info.versionName)
        }.getOrElse {
            AaPackageStatus(installed = false, versionName = null)
        }
    }
}
