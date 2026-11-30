package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneCoverageValidatorAndPolygonsTest {

    private val kannur = GeoPoint(11.8745, 75.3704)
    private val kochi = GeoPoint(9.9312, 76.2673)
    private val delhi = GeoPoint(28.6139, 77.2090)
    private val mumbai = GeoPoint(19.0760, 72.8777)

    @Test
    fun indiaZonePolygons_mapsMajorIndianCitiesToExpectedZones() {
        val cityExpectations = listOf(
            "Kannur" to GeoPoint(11.8745, 75.3704) to IndiaZone.SOUTHERN,
            "Kochi" to GeoPoint(9.9312, 76.2673) to IndiaZone.SOUTHERN,
            "Bengaluru" to GeoPoint(12.9716, 77.5946) to IndiaZone.SOUTHERN,
            "Chennai" to GeoPoint(13.0827, 80.2707) to IndiaZone.SOUTHERN,
            "Hyderabad" to GeoPoint(17.3850, 78.4867) to IndiaZone.SOUTHERN,
            "Mumbai" to GeoPoint(19.0760, 72.8777) to IndiaZone.WESTERN,
            "Pune" to GeoPoint(18.5204, 73.8567) to IndiaZone.WESTERN,
            "Panaji" to GeoPoint(15.4909, 73.8278) to IndiaZone.WESTERN,
            "Ahmedabad" to GeoPoint(23.0225, 72.5714) to IndiaZone.WESTERN,
            "Bhopal" to GeoPoint(23.2599, 77.4126) to IndiaZone.CENTRAL,
            "Raipur" to GeoPoint(21.2514, 81.6296) to IndiaZone.CENTRAL,
            "Lucknow" to GeoPoint(26.8467, 80.9462) to IndiaZone.CENTRAL,
            "Delhi" to GeoPoint(28.6139, 77.2090) to IndiaZone.NORTHERN,
            "Jaipur" to GeoPoint(26.9124, 75.7873) to IndiaZone.NORTHERN,
            "Chandigarh" to GeoPoint(30.7333, 76.7794) to IndiaZone.NORTHERN,
            "Kolkata" to GeoPoint(22.5726, 88.3639) to IndiaZone.EASTERN,
            "Bhubaneswar" to GeoPoint(20.2961, 85.8245) to IndiaZone.EASTERN,
            "Patna" to GeoPoint(25.5941, 85.1376) to IndiaZone.EASTERN,
            "Guwahati" to GeoPoint(26.1445, 91.7362) to IndiaZone.NORTH_EASTERN,
        )

        for ((cityAndCoord, expectedZone) in cityExpectations) {
            val (city, point) = cityAndCoord
            val zones = IndiaZonePolygons.zonesFor(point.lat, point.lng)
            assertTrue(
                "$city should be inside $expectedZone but got $zones",
                expectedZone in zones,
            )
            assertEquals(expectedZone, IndiaZonePolygons.primaryZoneFor(point.lat, point.lng))
        }
    }

    @Test
    fun validate_rejectsWhenNoZonesDownloaded() {
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Kochi" to kochi),
            downloadedZones = emptySet(),
        )
        assertTrue(result is ZoneCoverageResult.Issue.NoZonesDownloaded)
        val issue = result as ZoneCoverageResult.Issue.NoZonesDownloaded
        assertEquals(IndiaZone.SOUTHERN, issue.suggestedZone)
        assertEquals(IndiaZone.SOUTHERN, issue.requiredZone)
    }

    @Test
    fun validate_rejectsOriginOutsideDownloadedZones() {
        val result = ZoneCoverageValidator.validate(
            origin = delhi,
            stops = listOf("Kochi" to kochi),
            downloadedZones = setOf(IndiaZone.SOUTHERN),
        )
        assertTrue(result is ZoneCoverageResult.Issue.OriginOutsideDownloadedZones)
        val issue = result as ZoneCoverageResult.Issue.OriginOutsideDownloadedZones
        assertEquals(IndiaZone.NORTHERN, issue.originZone)
        assertEquals(IndiaZone.NORTHERN, issue.requiredZone)
    }

    @Test
    fun validate_rejectsDestinationOutsideDownloadedZones() {
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Mumbai" to mumbai),
            downloadedZones = setOf(IndiaZone.SOUTHERN),
        )
        assertTrue(result is ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones)
        val issue = result as ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones
        assertEquals(0, issue.stopIndex)
        assertEquals("Mumbai", issue.stopName)
        assertEquals(IndiaZone.WESTERN, issue.destinationZone)
        assertEquals(IndiaZone.WESTERN, issue.requiredZone)
    }

    @Test
    fun validate_rejectsCrossZoneRoutingEvenWhenBothZonesDownloaded() {
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Delhi" to delhi),
            downloadedZones = setOf(IndiaZone.SOUTHERN, IndiaZone.NORTHERN),
        )
        assertTrue(result is ZoneCoverageResult.Issue.CrossZoneNotSupported)
        val issue = result as ZoneCoverageResult.Issue.CrossZoneNotSupported
        assertEquals(IndiaZone.SOUTHERN, issue.originZone)
        assertEquals(IndiaZone.NORTHERN, issue.destinationZone)
        assertEquals("Delhi", issue.stopName)
        assertNull(issue.requiredZone)
    }

    @Test
    fun validate_allowsIntraZoneRoutingWithinDownloadedZone() {
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Kochi" to kochi),
            downloadedZones = setOf(IndiaZone.SOUTHERN),
        )
        assertEquals(ZoneCoverageResult.Covered(IndiaZone.SOUTHERN), result)
    }
}
