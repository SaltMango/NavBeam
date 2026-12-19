package io.github.saltmango.navbeam.dash.coordinator

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.dash.link.DashSession
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.media.CallController
import io.github.saltmango.navbeam.media.CallInfoProvider
import io.github.saltmango.navbeam.media.IncomingCall
import io.github.saltmango.navbeam.media.MediaInfoProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Bridges phone media playback and incoming call notifications onto [DashSession], and maps
 * incoming handlebar joystick button events (via active [DashProfile] input bindings) to call,
 * map zoom, or media transport controls.
 */
class DashHardwareInputBridge(
    private val mediaInfo: MediaInfoProvider,
    private val callController: CallController,
    private val profileProvider: () -> DashProfile,
    private val hasNotificationAccess: () -> Boolean,
    private val joystickCallAnswerEnabled: () -> Boolean,
    private val joystickBindingsProvider: () -> JoystickBindings = { JoystickBindings.DEFAULT },
    private val onVolumeAdjust: (Int) -> Unit = {},
    private val aaActiveProvider: () -> Boolean = { false },
    private val onAaScroll: (Int) -> Unit = {},
    private val onAaKey: (Int) -> Unit = {},
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val scope: CoroutineScope,
) {
    private var mediaObserveJob: Job? = null

    fun attachButtonHandler(
        session: DashSession,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onButtonLabel: (String) -> Unit,
    ) {
        session.onButton = { btn ->
            val code = btn.toInt() and 0xFF
            val call = CallInfoProvider.incomingCall.value
            val ringing = call?.incoming == true
            val active = call != null && !call.incoming
            val inputs = profileProvider().inputs

            val btnAnswer = inputs["callAnswer"] ?: -1
            val btnReject = inputs["callReject"] ?: -1

            val allowCallAnswer = joystickCallAnswerEnabled()
            val label = when {
                ringing && code == btnAnswer -> {
                    if (allowCallAnswer) {
                        answerCall(call)
                        "Call answered"
                    } else {
                        "Call answer disabled"
                    }
                }
                ringing && code == btnReject -> {
                    endCall(call)
                    "Call rejected"
                }
                active && code == btnReject -> {
                    endCall(call)
                    "Call ended"
                }
                else -> {
                    val slot = JoystickBindings.slotForCode(code, inputs)
                    if (slot == null || JoystickBindings.isLocked(slot)) {
                        "code 0x${code.toString(16).uppercase()}"
                    } else if (aaActiveProvider()) {
                        when (slot.control) {
                            JoystickBindings.Control.LEFT -> {
                                onAaScroll(-1)
                                "AA Previous"
                            }
                            JoystickBindings.Control.RIGHT -> {
                                onAaScroll(1)
                                "AA Next"
                            }
                            JoystickBindings.Control.UP -> {
                                onAaKey(io.github.saltmango.navbeam.aa.ServiceDiscoveryResponse.KEY_HOME)
                                "AA Home"
                            }
                            JoystickBindings.Control.DOWN -> {
                                onAaKey(io.github.saltmango.navbeam.aa.ServiceDiscoveryResponse.KEY_BACK)
                                "AA Back"
                            }
                            JoystickBindings.Control.CENTER -> {
                                onAaKey(io.github.saltmango.navbeam.aa.ServiceDiscoveryResponse.KEY_ENTER)
                                "AA Select"
                            }
                        }
                    } else {
                        when (joystickBindingsProvider()[slot]) {
                            JoystickBindings.Action.NOTHING -> "Nothing"
                            JoystickBindings.Action.ZOOM_IN -> {
                                onZoomIn()
                                "Zoom in (map)"
                            }
                            JoystickBindings.Action.ZOOM_OUT -> {
                                onZoomOut()
                                "Zoom out (map)"
                            }
                            JoystickBindings.Action.NEXT_SONG -> {
                                mediaInfo.skipNext()
                                "Next track"
                            }
                            JoystickBindings.Action.PREVIOUS_SONG -> {
                                mediaInfo.skipPrevious()
                                "Previous track"
                            }
                            JoystickBindings.Action.PLAY_PAUSE -> {
                                mediaInfo.togglePlayPause()
                                "Play / Pause"
                            }
                            JoystickBindings.Action.VOLUME_UP -> {
                                onVolumeAdjust(1)
                                "Volume up"
                            }
                            JoystickBindings.Action.VOLUME_DOWN -> {
                                onVolumeAdjust(-1)
                                "Volume down"
                            }
                        }
                    }
                }
            }

            AppLog.diag(
                "button",
                "0x%02X (ringing=%b active=%b) -> %s".format(code, ringing, active, label),
            )
            if (label != "Nothing" && label != "Call answer disabled" && !label.startsWith("code 0x")) {
                session.showActionEcho(label)
            }
            onButtonLabel(label)
        }
    }

    fun startMediaForwarding(session: DashSession) {
        val granted = hasNotificationAccess()
        AppLog.diag("media", "forwarding start — notification access=$granted")
        mediaInfo.start()
        mediaObserveJob?.cancel()
        mediaObserveJob = scope.launch(dispatchers.main) {
            launch {
                mediaInfo.nowPlaying.collect { np ->
                    AppLog.diag("media", "now-playing observed: active=${np != null}")
                    session.updateNowPlaying(np?.title, np?.album.orEmpty(), np?.artist.orEmpty())
                }
            }
            launch {
                CallInfoProvider.incomingCall.collect { call ->
                    AppLog.diag("media", "call observed: active=${call != null}")
                    session.updateCall(call?.caller, call?.incoming ?: true)
                }
            }
        }
    }

    fun stopMediaForwarding(session: DashSession) {
        mediaObserveJob?.cancel()
        mediaObserveJob = null
        mediaInfo.stop()
        session.updateNowPlaying(null, "", "")
        session.updateCall(null)
    }

    fun currentIncomingCallCaller(): String? =
        CallInfoProvider.incomingCall.value?.takeIf { it.incoming }?.caller

    private fun answerCall(c: IncomingCall) {
        val sent = c.answerIntent?.let { runCatching { it.send() }.isSuccess } ?: false
        if (!sent) callController.answer()
        AppLog.diag("media", "answer (notifAction=$sent)")
    }

    private fun endCall(c: IncomingCall) {
        val sent = c.declineIntent?.let { runCatching { it.send() }.isSuccess } ?: false
        if (!sent) callController.hangup()
        AppLog.diag("media", "end/reject (notifAction=$sent)")
    }
}
