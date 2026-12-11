package io.github.saltmango.navbeam.nav.voice

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Test

class VoicePhraseFormatterTest {

    private val pt = GeoPoint(12.9716, 77.5946)

    @Test
    fun turnPhrase_includesSanitizedRoadNameForTurns() {
        val m = Maneuver(
            type = ManeuverType.TURN_LEFT,
            instruction = "Turn left onto MG Road (NH 44) / Exit 2",
            location = pt,
            cumulativeMeters = 200.0,
        )
        assertEquals("turn left onto MG Road", VoicePhraseFormatter.turnPhrase(m))
        assertEquals("Now, turn left onto MG Road", VoicePhraseFormatter.formatNearPhrase(m))
        assertEquals("In 200 meters, turn left onto MG Road", VoicePhraseFormatter.formatFarPhrase(m, 250.0))
    }

    @Test
    fun turnPhrase_speaksRoundaboutExitNumberAndRoadName() {
        val m = Maneuver(
            type = ManeuverType.ROUNDABOUT,
            instruction = "At the roundabout, take the 2nd exit onto Outer Ring Rd",
            location = pt,
            cumulativeMeters = 450.0,
            rawGoogleManeuver = "roundabout-right",
        )
        assertEquals(
            "take the 2nd exit at the roundabout onto Outer Ring Rd",
            VoicePhraseFormatter.turnPhrase(m),
        )
    }

    @Test
    fun turnPhrase_handlesBlankInstructionAndArriveCleanly() {
        val blankTurn = Maneuver(
            type = ManeuverType.SHARP_RIGHT,
            instruction = "",
            location = pt,
            cumulativeMeters = 100.0,
        )
        assertEquals("sharp right", VoicePhraseFormatter.turnPhrase(blankTurn))

        val arrive = Maneuver(
            type = ManeuverType.ARRIVE,
            instruction = "Arrive at Destination",
            location = pt,
            cumulativeMeters = 500.0,
        )
        assertEquals("you have arrived", VoicePhraseFormatter.turnPhrase(arrive))
    }
}
