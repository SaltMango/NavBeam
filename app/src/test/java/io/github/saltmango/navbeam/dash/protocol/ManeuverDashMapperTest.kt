package io.github.saltmango.navbeam.dash.protocol

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Test

class ManeuverDashMapperTest {

    @Test
    fun dashCode_fallsBackGracefullyForPartialMaps() {
        val profile = DashTestProfiles.testProfile()

        val slightLeft = Maneuver(
            type = ManeuverType.SLIGHT_LEFT,
            instruction = "Turn slight left",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 100.0,
            rawGoogleManeuver = "TURN_SLIGHT_LEFT"
        )
        assertEquals(0x11, ManeuverDashMapper.dashCode(slightLeft, profile))

        val onRampRight = Maneuver(
            type = ManeuverType.SLIGHT_RIGHT,
            instruction = "Take ramp right",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 200.0,
            rawGoogleManeuver = "ON_RAMP_RIGHT"
        )
        assertEquals(0x12, ManeuverDashMapper.dashCode(onRampRight, profile))

        val arrive = Maneuver(
            type = ManeuverType.ARRIVE,
            instruction = "Arrive",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 300.0,
            rawGoogleManeuver = "DESTINATION"
        )
        assertEquals(0x00, ManeuverDashMapper.dashCode(arrive, profile))
    }

    @Test
    fun dashCode_resolvesRoundaboutExitsAndFallbackEnum() {
        val profile = DashTestProfiles.testProfile()

        val clockwise1 = Maneuver(
            type = ManeuverType.ROUNDABOUT,
            instruction = "At roundabout, take the 1st exit onto Main St",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 50.0,
            rawGoogleManeuver = "ROUNDABOUT_RIGHT"
        )
        assertEquals(1, ManeuverDashMapper.roundaboutExit(clockwise1))
        assertEquals(0x21, ManeuverDashMapper.dashCode(clockwise1, profile))

        val ccw3 = Maneuver(
            type = ManeuverType.ROUNDABOUT,
            instruction = "Take the third exit at rotary",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 80.0,
            rawGoogleManeuver = "ROUNDABOUT_COUNTERCLOCKWISE"
        )
        assertEquals(3, ManeuverDashMapper.roundaboutExit(ccw3))
        assertEquals(0x33, ManeuverDashMapper.dashCode(ccw3, profile))

        val osrmTurnLeft = Maneuver(
            type = ManeuverType.TURN_LEFT,
            instruction = "Turn left",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 120.0,
            rawGoogleManeuver = null
        )
        assertEquals(0x11, ManeuverDashMapper.dashCode(osrmTurnLeft, profile))
        assertEquals(0, ManeuverDashMapper.roundaboutExit(osrmTurnLeft))
    }
}
