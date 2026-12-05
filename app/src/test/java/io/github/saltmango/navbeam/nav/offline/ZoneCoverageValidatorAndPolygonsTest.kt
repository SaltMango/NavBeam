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
    private val london = GeoPoint(51.5072, -0.1276)
    private val oxford = GeoPoint(51.7520, -1.2577)
    private val edinburgh = GeoPoint(55.9533, -3.1883)

    private fun installedZone(
        countryId: String,
        zoneId: String,
        name: String,
        bbox: GeoBoundingBox? = null,
    ): InstalledZone = InstalledZone(
        key = ZoneKey(countryId, zoneId),
        countryName = countryId.replaceFirstChar { it.uppercaseChar() },
        name = name,
        coverage = "",
        version = "$countryId-2026-12",
        sha256 = "a".repeat(64),
        pmtilesFile = "$zoneId.pmtiles",
        poiFile = "$zoneId.poi",
        rd5Count = 1,
        bbox = bbox,
        totalBytes = 1024L,
        downloadedAtMs = 1_700_000_000_000L,
    )

    private fun descriptor(
        countryId: String,
        zoneId: String,
        name: String,
        bbox: GeoBoundingBox? = null,
    ): ZoneDescriptor = ZoneDescriptor(
        key = ZoneKey(countryId, zoneId),
        name = name,
        countryName = countryId.replaceFirstChar { it.uppercaseChar() },
        bbox = bbox,
    )

    @Test
    fun zonePolygons_mapsMajorIndianCitiesToExpectedKeys() {
        val cityExpectations = listOf(
            "Kannur" to GeoPoint(11.8745, 75.3704) to ZoneKey("india", "southern-zone"),
            "Kochi" to GeoPoint(9.9312, 76.2673) to ZoneKey("india", "southern-zone"),
            "Bengaluru" to GeoPoint(12.9716, 77.5946) to ZoneKey("india", "southern-zone"),
            "Chennai" to GeoPoint(13.0827, 80.2707) to ZoneKey("india", "southern-zone"),
            "Hyderabad" to GeoPoint(17.3850, 78.4867) to ZoneKey("india", "southern-zone"),
            "Mumbai" to GeoPoint(19.0760, 72.8777) to ZoneKey("india", "western-zone"),
            "Pune" to GeoPoint(18.5204, 73.8567) to ZoneKey("india", "western-zone"),
            "Panaji" to GeoPoint(15.4909, 73.8278) to ZoneKey("india", "western-zone"),
            "Ahmedabad" to GeoPoint(23.0225, 72.5714) to ZoneKey("india", "western-zone"),
            "Bhopal" to GeoPoint(23.2599, 77.4126) to ZoneKey("india", "central-zone"),
            "Raipur" to GeoPoint(21.2514, 81.6296) to ZoneKey("india", "central-zone"),
            "Lucknow" to GeoPoint(26.8467, 80.9462) to ZoneKey("india", "central-zone"),
            "Delhi" to GeoPoint(28.6139, 77.2090) to ZoneKey("india", "northern-zone"),
            "Jaipur" to GeoPoint(26.9124, 75.7873) to ZoneKey("india", "northern-zone"),
            "Chandigarh" to GeoPoint(30.7333, 76.7794) to ZoneKey("india", "northern-zone"),
            "Kolkata" to GeoPoint(22.5726, 88.3639) to ZoneKey("india", "eastern-zone"),
            "Bhubaneswar" to GeoPoint(20.2961, 85.8245) to ZoneKey("india", "eastern-zone"),
            "Patna" to GeoPoint(25.5941, 85.1376) to ZoneKey("india", "eastern-zone"),
            "Guwahati" to GeoPoint(26.1445, 91.7362) to ZoneKey("india", "north-eastern-zone"),
        )

        for ((cityAndCoord, expectedKey) in cityExpectations) {
            val (city, point) = cityAndCoord
            val keys = ZonePolygons.matchingIndiaKeys(point.lat, point.lng)
            assertTrue(
                "$city should be inside $expectedKey but got $keys",
                expectedKey in keys,
            )
            assertEquals(expectedKey, keys.firstOrNull())
        }
    }

    @Test
    fun validate_rejectsWhenNoZonesDownloadedAndSuggestsMatchingCatalogZone() {
        val ukSouth = descriptor(
            countryId = "uk",
            zoneId = "england-south",
            name = "Southern England",
            bbox = GeoBoundingBox(minLon = -5.8, minLat = 49.9, maxLon = 1.8, maxLat = 52.3),
        )
        val indiaResult = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Kochi" to kochi),
            downloadedZones = emptySet(),
        )
        assertTrue(indiaResult is ZoneCoverageResult.Issue.NoZonesDownloaded)
        val indiaIssue = indiaResult as ZoneCoverageResult.Issue.NoZonesDownloaded
        assertEquals(ZoneKey("india", "southern-zone"), indiaIssue.suggestedZone?.key)
        assertEquals(ZoneKey("india", "southern-zone"), indiaIssue.requiredZone?.key)

        val ukResult = ZoneCoverageValidator.validate(
            origin = london,
            stops = listOf("Oxford" to oxford),
            downloadedZones = emptySet(),
            catalogZones = listOf(ukSouth),
        )
        assertTrue(ukResult is ZoneCoverageResult.Issue.NoZonesDownloaded)
        val ukIssue = ukResult as ZoneCoverageResult.Issue.NoZonesDownloaded
        assertEquals(ukSouth.key, ukIssue.suggestedZone?.key)
    }

    @Test
    fun validate_rejectsOriginOutsideDownloadedZones() {
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val result = ZoneCoverageValidator.validate(
            origin = delhi,
            stops = listOf("Kochi" to kochi),
            downloadedZones = setOf(southern),
        )
        assertTrue(result is ZoneCoverageResult.Issue.OriginOutsideDownloadedZones)
        val issue = result as ZoneCoverageResult.Issue.OriginOutsideDownloadedZones
        assertEquals(ZoneKey("india", "northern-zone"), issue.originZone?.key)
        assertEquals(ZoneKey("india", "northern-zone"), issue.requiredZone?.key)
    }

    @Test
    fun validate_rejectsDestinationOutsideDownloadedZones() {
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Mumbai" to mumbai),
            downloadedZones = setOf(southern),
        )
        assertTrue(result is ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones)
        val issue = result as ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones
        assertEquals(0, issue.stopIndex)
        assertEquals("Mumbai", issue.stopName)
        assertEquals(ZoneKey("india", "western-zone"), issue.destinationZone?.key)
        assertEquals(ZoneKey("india", "western-zone"), issue.requiredZone?.key)
    }

    @Test
    fun validate_rejectsCrossZoneRoutingEvenWhenBothZonesDownloaded() {
        val southern = installedZone("india", "southern-zone", "Southern Zone")
        val northern = installedZone("india", "northern-zone", "Northern Zone")
        val result = ZoneCoverageValidator.validate(
            origin = kannur,
            stops = listOf("Delhi" to delhi),
            downloadedZones = setOf(southern, northern),
        )
        assertTrue(result is ZoneCoverageResult.Issue.CrossZoneNotSupported)
        val issue = result as ZoneCoverageResult.Issue.CrossZoneNotSupported
        assertEquals(southern.key, issue.originZone.key)
        assertEquals(northern.key, issue.destinationZone.key)
        assertEquals("Delhi", issue.stopName)
        assertNull(issue.requiredZone)
    }

    @Test
    fun validate_allowsIntraZoneRoutingWithinDynamicCatalogBboxAndNullBboxFallback() {
        val ukSouth = installedZone(
            countryId = "uk",
            zoneId = "england-south",
            name = "Southern England",
            bbox = GeoBoundingBox(minLon = -5.8, minLat = 49.9, maxLon = 1.8, maxLat = 52.3),
        )
        val scotlandCatalog = descriptor(
            countryId = "uk",
            zoneId = "scotland",
            name = "Scotland",
            bbox = GeoBoundingBox(minLon = -7.6, minLat = 54.6, maxLon = -0.7, maxLat = 60.9),
        )

        val covered = ZoneCoverageValidator.validate(
            origin = london,
            stops = listOf("Oxford" to oxford),
            downloadedZones = setOf(ukSouth),
            catalogZones = listOf(ukSouth.toDescriptor(), scotlandCatalog),
        )
        assertEquals(ZoneCoverageResult.Covered(ukSouth), covered)

        val outside = ZoneCoverageValidator.validate(
            origin = london,
            stops = listOf("Edinburgh" to edinburgh),
            downloadedZones = setOf(ukSouth),
            catalogZones = listOf(ukSouth.toDescriptor(), scotlandCatalog),
        )
        assertTrue(outside is ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones)
        val issue = outside as ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones
        assertEquals(scotlandCatalog.key, issue.destinationZone?.key)

        // Manual/legacy zone without a catalog bbox still permits local routing when no other
        // catalog zone claims the coordinate.
        val unboundedCustom = installedZone("custom", "custom-zone", "Custom Zone", bbox = null)
        val unboundedResult = ZoneCoverageValidator.validate(
            origin = london,
            stops = listOf("Oxford" to oxford),
            downloadedZones = setOf(unboundedCustom),
        )
        assertEquals(ZoneCoverageResult.Covered(unboundedCustom), unboundedResult)
    }
}
