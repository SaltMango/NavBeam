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
        )
        assertEquals(0x11, ManeuverDashMapper.dashCode(slightLeft, profile))

        val onRampRight = Maneuver(
            type = ManeuverType.ON_RAMP_RIGHT,
            instruction = "Take ramp right",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 200.0,
        )
        assertEquals(0x12, ManeuverDashMapper.dashCode(onRampRight, profile))

        val arrive = Maneuver(
            type = ManeuverType.ARRIVE,
            instruction = "Arrive",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 300.0,
        )
        assertEquals(0x00, ManeuverDashMapper.dashCode(arrive, profile))
    }

    @Test
    fun dashCode_resolvesRoundaboutExitsAndDirectionsForGoogleAndOsm() {
        val profile = DashTestProfiles.testProfile().let { base ->
            base.copy(
                maneuvers = base.maneuvers + mapOf(
                    "ROUNDABOUT" to 0x0A,
                    "LANE_GUIDANCE_LEFT" to 0x2B,
                    "LANE_GUIDANCE_RIGHT" to 0x2C,
                    "FORK_LEFT" to 0x06,
                    "OFF_RAMP_RIGHT" to 0x07,
                    "OFF_RAMP_LEFT" to 0x08,
                    "ON_RAMP_RIGHT" to 0x1D,
                    "OFF_RAMP_SLIGHT_LEFT" to 0x2E,
                    "DEPART" to 0x3C,
                    "TURN_U_TURN_COUNTERCLOCKWISE" to 0x3D,
                    "FERRY_BOAT" to 0x3E,
                    "FERRY_TRAIN" to 0x3F,
                )
            )
        }

        // Google-style instruction parsing fallback
        val clockwise1 = Maneuver(
            type = ManeuverType.ROUNDABOUT,
            instruction = "At roundabout, take the 1st exit onto Main St",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 50.0,
        )
        assertEquals(1, ManeuverDashMapper.roundaboutExit(clockwise1))
        assertEquals(0x21, ManeuverDashMapper.dashCode(clockwise1, profile))

        // Unknown exit falls back to base ROUNDABOUT (0x0A), not ROUNDABOUT_2
        val clockwiseUnknown = Maneuver(
            type = ManeuverType.ROUNDABOUT,
            instruction = "Enter the roundabout",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 60.0,
        )
        assertEquals(0, ManeuverDashMapper.roundaboutExit(clockwiseUnknown))
        assertEquals(0x0A, ManeuverDashMapper.dashCode(clockwiseUnknown, profile))

        // OSM/BRouter structured exitNumber takes precedence over text
        val ccw3 = Maneuver(
            type = ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE,
            instruction = "Take exit 3 at the roundabout",
            location = GeoPoint(0.0, 0.0),
            cumulativeMeters = 80.0,
            roundaboutExit = 3,
        )
        assertEquals(3, ManeuverDashMapper.roundaboutExit(ccw3))
        assertEquals(0x33, ManeuverDashMapper.dashCode(ccw3, profile))

        // Keep left/right, fork/off-ramp, and shifted tail codes
        assertEquals(0x2B, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.KEEP_LEFT, "Keep left", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x2C, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.KEEP_RIGHT, "Keep right", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x06, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.FORK_LEFT, "Keep left at fork", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x07, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.OFF_RAMP_RIGHT, "Take exit right", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x08, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.OFF_RAMP_LEFT, "Take exit left", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x1D, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.ON_RAMP_RIGHT, "On ramp right", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x2E, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.OFF_RAMP_SLIGHT_LEFT, "Exit slight left", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x3C, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.DEPART, "Depart", GeoPoint(0.0, 0.0), 0.0), profile))
        assertEquals(0x3D, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.UTURN_COUNTERCLOCKWISE, "U-turn", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x3E, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.FERRY_BOAT, "Take ferry", GeoPoint(0.0, 0.0), 10.0), profile))
        assertEquals(0x3F, ManeuverDashMapper.dashCode(Maneuver(ManeuverType.FERRY_TRAIN, "Take rail ferry", GeoPoint(0.0, 0.0), 10.0), profile))

        // Provider-agnostic Google & OSRM mappings
        assertEquals(ManeuverType.FORK_LEFT, ManeuverType.fromGoogle("FORK_LEFT"))
        assertEquals(ManeuverType.ON_RAMP_RIGHT, ManeuverType.fromGoogle("ON_RAMP_RIGHT"))
        assertEquals(ManeuverType.OFF_RAMP_SLIGHT_LEFT, ManeuverType.fromGoogle("OFF_RAMP_SLIGHT_LEFT"))
        assertEquals(ManeuverType.KEEP_LEFT, ManeuverType.fromOsrm("fork", "slight left"))
        assertEquals(ManeuverType.OFF_RAMP_RIGHT, ManeuverType.fromOsrm("off ramp", "right"))
        assertEquals(ManeuverType.ROUNDABOUT_COUNTERCLOCKWISE, ManeuverType.fromOsrm("roundabout", "left"))
        assertEquals(3, ManeuverType.parseRoundaboutExit("Take exit 3 at the roundabout"))
    }
}
