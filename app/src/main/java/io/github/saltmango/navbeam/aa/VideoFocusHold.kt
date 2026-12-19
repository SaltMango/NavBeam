package io.github.saltmango.navbeam.aa

/**
 * Whether Android Auto's video focus is held away on purpose: the dash shows its analog screen and REau makes no video for it ([com.reau.app.service.AnalogHold]). While
 * it is held no gain is granted (not to Android Auto's own request, not at the video channel's setup) and no keyframe cycle is made (the cycle would give the focus back). Read by the read
 * thread, the send thread and the session's timer, written by the owner of the hold: [held] is volatile and each change says whether it changed anything. Pure, so the JVM tests cover it.
 */
internal class VideoFocusHold {
    @Volatile var held = false
        private set

    /** The focus is taken away and kept away; true when it was not held already. */
    @Synchronized
    fun hold(): Boolean {
        if (held) return false
        held = true
        return true
    }

    /** The focus goes back; true when it was held. */
    @Synchronized
    fun release(): Boolean {
        if (!held) return false
        held = false
        return true
    }

    /** Whether a gain may go to Android Auto now. */
    fun mayGrant(): Boolean = !held
}
