package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.core.GeoPoint

/**
 * Result of validating a route request or destination against installed offline zones.
 *
 * Offline routing is restricted to a single installed zone; cross-zone routing and
 * destinations outside installed zones are rejected with actionable metadata.
 */
sealed interface ZoneCoverageResult {
    data class Covered(val zone: InstalledZone) : ZoneCoverageResult

    sealed interface Issue : ZoneCoverageResult {
        val message: String
        val requiredZone: ZoneDescriptor?

        data class NoZonesDownloaded(
            val suggestedZone: ZoneDescriptor?,
            override val message: String = buildString {
                append("Download an offline map zone first")
                if (suggestedZone != null) {
                    append(" (${suggestedZone.name} covers this area)")
                }
                append(".")
            },
        ) : Issue {
            override val requiredZone: ZoneDescriptor? = suggestedZone
        }

        data class OriginOutsideDownloadedZones(
            val originZone: ZoneDescriptor?,
            override val message: String = if (originZone != null) {
                "Your current location is in ${originZone.name}, which isn't downloaded yet."
            } else {
                "Your current location is outside any downloaded offline zone."
            },
        ) : Issue {
            override val requiredZone: ZoneDescriptor? = originZone
        }

        data class DestinationOutsideDownloadedZones(
            val stopIndex: Int,
            val stopName: String,
            val destinationZone: ZoneDescriptor?,
            override val message: String = if (destinationZone != null) {
                "\"$stopName\" is in ${destinationZone.name}. Download it to route here."
            } else {
                "\"$stopName\" is outside any downloaded offline zone."
            },
        ) : Issue {
            override val requiredZone: ZoneDescriptor? = destinationZone
        }

        data class CrossZoneNotSupported(
            val originZone: ZoneDescriptor,
            val destinationZone: ZoneDescriptor,
            val stopName: String,
            override val message: String =
                "Cross-zone routing isn't supported (current: ${originZone.name}, " +
                    "\"$stopName\": ${destinationZone.name}). Choose a destination in ${originZone.name}.",
        ) : Issue {
            override val requiredZone: ZoneDescriptor? = null
        }
    }
}

object ZoneCoverageValidator {

    /** Returns true if ([lat], [lng]) falls within [zone]'s polygon (when registered) or `bbox`. */
    fun zoneContains(zone: ZoneDescriptor, lat: Double, lng: Double): Boolean {
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return false
        }
        return if (ZonePolygons.hasPolygon(zone.key)) {
            ZonePolygons.contains(zone.key, lat, lng)
        } else {
            zone.bbox?.contains(lat, lng) == true
        }
    }

    /**
     * Checks whether [origin] and all [stops] are covered by a single installed [InstalledZone].
     * When [origin] is null (no GPS fix yet), validates that all stops share one installed zone.
     */
    fun validate(
        origin: GeoPoint?,
        stops: List<Pair<String, GeoPoint>>,
        downloadedZones: Set<InstalledZone>,
        catalogZones: List<ZoneDescriptor> = emptyList(),
    ): ZoneCoverageResult {
        val candidatePool = buildCandidatePool(downloadedZones, catalogZones)
        val firstStop = stops.firstOrNull()
        if (downloadedZones.isEmpty()) {
            val suggested = origin?.let { findSuggestedZone(candidatePool, it.lat, it.lng) }
                ?: firstStop?.second?.let { findSuggestedZone(candidatePool, it.lat, it.lng) }
            return ZoneCoverageResult.Issue.NoZonesDownloaded(suggestedZone = suggested)
        }

        val downloadedByKey = downloadedZones.associateBy { it.key }
        val boundedInstalled = downloadedZones.filter { ZonePolygons.hasPolygon(it.key) || it.bbox != null }
        val unboundedInstalled = downloadedZones.filter { !ZonePolygons.hasPolygon(it.key) && it.bbox == null }

        fun matchInstalled(lat: Double, lng: Double): List<InstalledZone> {
            val matchedBounded = boundedInstalled.filter { zoneContains(it.toDescriptor(), lat, lng) }
            return if (matchedBounded.isNotEmpty()) {
                matchedBounded
            } else if (unboundedInstalled.isNotEmpty() && findSuggestedZone(candidatePool, lat, lng) == null) {
                unboundedInstalled
            } else {
                emptyList()
            }
        }

        val downloadedOriginZones = origin?.let { matchInstalled(it.lat, it.lng) }
        if (origin != null && downloadedOriginZones != null && downloadedOriginZones.isEmpty()) {
            val suggested = findSuggestedZone(candidatePool, origin.lat, origin.lng)
            return ZoneCoverageResult.Issue.OriginOutsideDownloadedZones(
                originZone = suggested?.takeIf { it.key !in downloadedByKey },
            )
        }

        if (stops.isEmpty()) {
            val activeZone = downloadedOriginZones?.firstOrNull() ?: downloadedZones.first()
            return ZoneCoverageResult.Covered(activeZone)
        }

        val stopZoneMatches = stops.mapIndexed { idx, (name, point) ->
            val downloadedMatches = matchInstalled(point.lat, point.lng)
            val suggested = findSuggestedZone(candidatePool, point.lat, point.lng)
            Triple(idx, name.ifBlank { "Destination" }, suggested to downloadedMatches)
        }

        for ((idx, name, pair) in stopZoneMatches) {
            val (suggested, downloadedMatches) = pair
            if (downloadedMatches.isEmpty()) {
                return ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones(
                    stopIndex = idx,
                    stopName = name,
                    destinationZone = suggested?.takeIf { it.key !in downloadedByKey },
                )
            }
        }

        // Single-zone invariant: all stops (and origin, if known) must share at least one installed zone.
        var commonZones: Set<InstalledZone> = downloadedOriginZones?.toSet() ?: downloadedZones
        for ((_, name, pair) in stopZoneMatches) {
            val (_, stopDownloaded) = pair
            val next = commonZones intersect stopDownloaded.toSet()
            if (next.isEmpty()) {
                val referenceZone = commonZones.first().toDescriptor()
                val targetZone = stopDownloaded.first().toDescriptor()
                return ZoneCoverageResult.Issue.CrossZoneNotSupported(
                    originZone = referenceZone,
                    destinationZone = targetZone,
                    stopName = name,
                )
            }
            commonZones = next
        }

        return ZoneCoverageResult.Covered(commonZones.first())
    }

    private fun buildCandidatePool(
        downloadedZones: Set<InstalledZone>,
        catalogZones: List<ZoneDescriptor>,
    ): List<ZoneDescriptor> {
        if (catalogZones.isEmpty()) {
            return downloadedZones.map { it.toDescriptor() }
        }
        val seen = LinkedHashMap<ZoneKey, ZoneDescriptor>(catalogZones.size + downloadedZones.size)
        for (z in catalogZones) seen[z.key] = z
        for (z in downloadedZones) seen.putIfAbsent(z.key, z.toDescriptor())
        return seen.values.toList()
    }

    private fun findSuggestedZone(pool: List<ZoneDescriptor>, lat: Double, lng: Double): ZoneDescriptor? {
        val fromPool = pool.firstOrNull { zoneContains(it, lat, lng) }
        if (fromPool != null) return fromPool
        return ZonePolygons.matchingIndiaKeys(lat, lng).firstOrNull()?.let { key ->
            ZoneDescriptor(
                key = key,
                name = key.zoneId.split('-').joinToString(" ") { part ->
                    part.replaceFirstChar { it.uppercaseChar() }
                },
                countryName = key.countryId.replaceFirstChar { it.uppercaseChar() },
                bbox = null,
            )
        }
    }
}
