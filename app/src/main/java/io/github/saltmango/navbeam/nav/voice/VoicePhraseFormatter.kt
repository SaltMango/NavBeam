package io.github.saltmango.navbeam.nav.voice

import io.github.saltmango.navbeam.dash.protocol.ManeuverDashMapper
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import java.util.Locale

/** Pure-Kotlin formatter turning routing [Maneuver]s into concise spoken TTS phrases. */
object VoicePhraseFormatter {

    fun formatNearPhrase(maneuver: Maneuver): String = "Now, ${turnPhrase(maneuver)}"

    fun formatFarPhrase(maneuver: Maneuver, distanceM: Double): String =
        "In ${roundDist(distanceM)}, ${turnPhrase(maneuver)}"

    fun turnPhrase(maneuver: Maneuver): String {
        if (maneuver.type == ManeuverType.ARRIVE) {
            return "you have arrived"
        }

        val action = when (maneuver.type) {
            ManeuverType.TURN_LEFT -> "turn left"
            ManeuverType.TURN_RIGHT -> "turn right"
            ManeuverType.SLIGHT_LEFT -> "keep left"
            ManeuverType.SLIGHT_RIGHT -> "keep right"
            ManeuverType.SHARP_LEFT -> "sharp left"
            ManeuverType.SHARP_RIGHT -> "sharp right"
            ManeuverType.UTURN -> "make a U-turn"
            ManeuverType.ROUNDABOUT -> {
                val exit = ManeuverDashMapper.roundaboutExit(maneuver)
                if (exit in 1..9) {
                    "take the ${ordinal(exit)} exit at the roundabout"
                } else {
                    "enter the roundabout"
                }
            }
            else -> "continue straight"
        }

        val target = extractTargetPhrase(maneuver.instruction)
        return if (target != null) "$action $target" else action
    }

    internal fun roundDist(m: Double): String = when {
        m >= 1000 -> String.format(Locale.US, "%.1f kilometers", m / 1000.0)
        m >= 500 -> "500 meters"
        m >= 200 -> "200 meters"
        else -> "${(((m / 50).toInt()) * 50).coerceAtLeast(50)} meters"
    }

    internal fun extractTargetPhrase(instruction: String?): String? {
        val raw = instruction?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val markers = listOf(" onto " to "onto", " toward " to "toward", " on " to "on")
        for ((needle, preposition) in markers) {
            val idx = raw.indexOf(needle, ignoreCase = true)
            if (idx != -1) {
                val after = raw.substring(idx + needle.length)
                val cleaned = sanitizeTarget(after)
                if (cleaned != null) {
                    return "$preposition $cleaned"
                }
            }
        }
        return null
    }

    private fun sanitizeTarget(rawTarget: String): String? {
        var text = rawTarget.trim()
        val cutDelimiters = listOf("(", "/", " Pass by ", " Destination will be", " Toll road", " Partial toll")
        for (delimiter in cutDelimiters) {
            val idx = text.indexOf(delimiter, ignoreCase = true)
            if (idx != -1) {
                text = text.substring(0, idx).trim()
            }
        }
        val periodIdx = text.indexOf('.')
        if (periodIdx != -1) {
            text = text.substring(0, periodIdx).trim()
        }
        val commaIdx = text.indexOf(',')
        if (commaIdx != -1) {
            text = text.substring(0, commaIdx).trim()
        }
        text = text.trimEnd(' ', '-', ':')
        if (text.length !in 2..40) return null
        if (text.equals("the left", ignoreCase = true) || text.equals("the right", ignoreCase = true)) {
            return null
        }
        return text
    }

    private fun ordinal(n: Int): String = when (n) {
        1 -> "1st"
        2 -> "2nd"
        3 -> "3rd"
        else -> "${n}th"
    }
}
