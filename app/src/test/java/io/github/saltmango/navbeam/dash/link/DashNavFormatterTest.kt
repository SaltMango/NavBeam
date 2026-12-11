package io.github.saltmango.navbeam.dash.link

import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.dash.protocol.DashCommands
import io.github.saltmango.navbeam.dash.protocol.DashPacket
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import io.github.saltmango.navbeam.nav.engine.Destination
import io.github.saltmango.navbeam.nav.engine.DestinationState
import io.github.saltmango.navbeam.nav.engine.GpsState
import io.github.saltmango.navbeam.nav.engine.ManeuverState
import io.github.saltmango.navbeam.nav.engine.NavigationGpsStatus
import io.github.saltmango.navbeam.nav.engine.NavigationState
import io.github.saltmango.navbeam.nav.engine.RouteProgress
import io.github.saltmango.navbeam.nav.routing.Maneuver
import io.github.saltmango.navbeam.nav.routing.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashNavFormatterTest {

    private val profile = DashTestProfiles.testProfile()

    @Test
    fun toDashDistance_splitsMetersAndTenthsOfKm() {
        assertEquals(0 to DashCommands.unitMeters(profile), DashNavFormatter.toDashDistance(profile, -15.0))
        assertEquals(450 to DashCommands.unitMeters(profile), DashNavFormatter.toDashDistance(profile, 450.0))
        assertEquals(999 to DashCommands.unitMeters(profile), DashNavFormatter.toDashDistance(profile, 999.9))
        assertEquals(10 to DashCommands.unitKmTenths(profile), DashNavFormatter.toDashDistance(profile, 1000.0))
        assertEquals(12 to DashCommands.unitKmTenths(profile), DashNavFormatter.toDashDistance(profile, 1250.0))
        assertEquals(0xFFFF to DashCommands.unitKmTenths(profile), DashNavFormatter.toDashDistance(profile, 10_000_000.0))
    }

    @Test
    fun sanitizeRoadName_stripsPrefixParentheticalsSlashAndTruncates() {
        assertNull(DashNavFormatter.sanitizeRoadName(null))
        assertEquals("MG Road", DashNavFormatter.sanitizeRoadName("Turn left onto MG Road (NH 44) / Exit 2"))
        assertEquals("1234567890123456789012...", DashNavFormatter.sanitizeRoadName("Turn right onto 12345678901234567890123456"))
    }

    @Test
    fun initialSnapshot_usesDepartAndBlank() {
        val snap = DashNavFormatter.initialSnapshot(profile)
        assertFalse(snap.active)
        assertEquals(DashCommands.maneuverCode(profile, "DEPART"), snap.maneuver)
        assertEquals(DashCommands.maneuverCode(profile, "BLANK"), snap.secondaryManeuver)
        assertEquals(0, snap.primaryDist)
        assertEquals(0, snap.secondaryDist)
    }

    @Test
    fun formatNavSnapshot_returnsNullWhenRemainingDistanceMissing() {
        val state = NavigationState(
            destination = DestinationState(Destination("Cafe", 12.9, 77.6)),
            gps = GpsState(gpsStatus = NavigationGpsStatus.GOOD),
            progress = RouteProgress(remainingDistance = null),
            maneuver = ManeuverState(),
        )
        assertNull(DashNavFormatter.formatNavSnapshot(state, profile, 1_000_000L))
    }

    @Test
    fun formatNavSnapshot_usesDestinationGlyphWhenNoUpcomingManeuver() {
        val state = NavigationState(
            destination = DestinationState(Destination("Cafe", 12.9, 77.6)),
            gps = GpsState(gpsStatus = NavigationGpsStatus.GOOD),
            progress = RouteProgress(remainingDistance = 250.0, etaSeconds = 30),
            maneuver = ManeuverState(nextManeuver = null, secondaryManeuver = null),
        )
        val snap = DashNavFormatter.formatNavSnapshot(state, profile, 1_000_000L)
        assertNotNull(snap)
        assertEquals(DashCommands.maneuverCode(profile, "DESTINATION"), snap!!.maneuver)
        assertEquals(250, snap.primaryDist)
    }

    @Test
    fun formatNavSnapshot_keepsSecondaryDistanceAfterPrimaryOnSameUnit() {
        val primary = Maneuver(ManeuverType.TURN_LEFT, "Turn left onto Oak St", GeoPoint(12.9, 77.6), 300.0)
        val secondary = Maneuver(ManeuverType.TURN_RIGHT, "Turn right onto Pine Ave", GeoPoint(12.91, 77.61), 300.0)
        val state = NavigationState(
            destination = DestinationState(Destination("Office", 12.92, 77.62)),
            gps = GpsState(gpsStatus = NavigationGpsStatus.GOOD),
            progress = RouteProgress(
                progress = 100.0,
                remainingDistance = 2400.0,
                etaSeconds = 300,
            ),
            maneuver = ManeuverState(nextManeuver = primary, secondaryManeuver = secondary),
        )

        val snap = DashNavFormatter.formatNavSnapshot(state, profile, 1_700_000_000_000L)
        assertNotNull(snap)
        snap!!
        assertTrue(snap.active)
        assertEquals(0x11, snap.maneuver)
        assertEquals(0x12, snap.secondaryManeuver)
        assertEquals(200, snap.primaryDist)
        assertEquals(201, snap.secondaryDist)
        assertEquals(snap.primaryUnit, snap.secondaryUnit)
        assertEquals(24, snap.totalDist)
        assertEquals(DashCommands.unitKmTenths(profile), snap.totalUnit)
        assertEquals("Oak St", snap.instruction)
        assertNotNull(snap.etaHHMM)
    }

    @Test
    fun buildPackets_respectsUnknownManeuverOverride() {
        val snap = NavInfoSnapshot(
            maneuver = 0x11,
            secondaryManeuver = 0x15,
            primaryDist = 150,
            primaryUnit = DashCommands.unitMeters(profile),
            totalDist = 20,
            totalUnit = DashCommands.unitKmTenths(profile),
            etaHHMM = "1230",
            instruction = "Oak St",
            active = true,
        )

        val routeCard = DashNavFormatter.buildRouteCardPacket(
            profile = profile,
            destinationName = "Office",
            snapshot = snap,
            projectionOn = true,
            forceUnknownManeuver = true,
        )
        val activeNav = DashNavFormatter.buildActiveNavPacket(
            profile = profile,
            snapshot = snap,
            projectionOn = false,
            forceUnknownManeuver = true,
        )

        val offset = 4 + DashPacket.fixedHeader(profile.protocol).size + 1
        val routeTlvs = DashPacket.parseIncoming(routeCard, offset)
        val activeTlvs = DashPacket.parseIncoming(activeNav, offset)

        val unknownByte = DashCommands.maneuverCode(profile, "UNKNOWN").toByte()
        assertEquals(
            unknownByte,
            routeTlvs.first { it.type == profile.commands.navTags.primaryManeuverTag.type && it.sub == profile.commands.navTags.primaryManeuverTag.sub }.value.single(),
        )
        assertEquals(
            unknownByte,
            activeTlvs.first { it.type == profile.commands.navTags.primaryManeuverTag.type && it.sub == profile.commands.navTags.primaryManeuverTag.sub }.value.single(),
        )
    }
}
