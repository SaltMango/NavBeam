package io.github.saltmango.navbeam.aa

/**
 * Formats concise diagnostic lines for TCP dials, handshake responses, mute streaks, and hurried waits.
 */
internal object DialLog {
    fun accepted(dial: Int, quietMs: Long?) =
        "AaController: dial $dial accepted" + (quietMs?.let { " (no socket open for $it ms before it)" } ?: "")

    fun answered(dial: Int, sinceDialMs: Long) =
        "AaController: Android Auto answered handshake of dial $dial after $sinceDialMs ms"

    fun mute(dial: Int, heldMs: Long, inARow: Int, nextMs: Long) =
        "AaController: dial $dial got no answer in $heldMs ms (mute $inARow in a row); next dial in $nextMs ms with no socket open"

    fun hurried(why: String) =
        "AaController: dial backoff reset ($why): spacing starts from ${DialPace.BASE_MS / 1_000} s again"
}
