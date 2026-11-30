package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.core.GeoPoint

/**
 * Result of validating a route request or destination against downloaded [IndiaZone]s.
 *
 * Offline routing is restricted to a single downloaded zone; cross-zone routing and
 * destinations outside downloaded zones are rejected with actionable metadata.
 */
sealed interface ZoneCoverageResult {
    data class Covered(val zone: IndiaZone) : ZoneCoverageResult

    sealed interface Issue : ZoneCoverageResult {
        val message: String
        val requiredZone: IndiaZone?

        data class NoZonesDownloaded(
            val suggestedZone: IndiaZone?,
            override val message: String = buildString {
                append("Download an offline India zone map first")
                if (suggestedZone != null) {
                    append(" (${suggestedZone.displayName} covers this area)")
                }
                append(".")
            },
        ) : Issue {
            override val requiredZone: IndiaZone? = suggestedZone
        }

        data class OriginOutsideDownloadedZones(
            val originZone: IndiaZone?,
            override val message: String = if (originZone != null) {
                "Your current location is in ${originZone.displayName}, which isn't downloaded yet."
            } else {
                "Your current location is outside any downloaded India zone."
            },
        ) : Issue {
            override val requiredZone: IndiaZone? = originZone
        }

        data class DestinationOutsideDownloadedZones(
            val stopIndex: Int,
            val stopName: String,
            val destinationZone: IndiaZone?,
            override val message: String = if (destinationZone != null) {
                "\"$stopName\" is in ${destinationZone.displayName}. Download it to route here."
            } else {
                "\"$stopName\" is outside any downloaded India zone."
            },
        ) : Issue {
            override val requiredZone: IndiaZone? = destinationZone
        }

        data class CrossZoneNotSupported(
            val originZone: IndiaZone,
            val destinationZone: IndiaZone,
            val stopName: String,
            override val message: String =
                "Cross-zone routing isn't supported (current: ${originZone.displayName}, " +
                    "\"$stopName\": ${destinationZone.displayName}). Choose a destination in ${originZone.displayName}.",
        ) : Issue {
            override val requiredZone: IndiaZone? = null
        }
    }
}

object ZoneCoverageValidator {

    /**
     * Checks whether [origin] and all [stops] are covered by a single downloaded [IndiaZone].
     * When [origin] is null (no GPS fix yet), validates that all stops share one downloaded zone.
     */
    fun validate(
        origin: GeoPoint?,
        stops: List<Pair<String, GeoPoint>>,
        downloadedZones: Set<IndiaZone>,
    ): ZoneCoverageResult {
        val firstStop = stops.firstOrNull()
        if (downloadedZones.isEmpty()) {
            val suggested = origin?.let { IndiaZonePolygons.primaryZoneFor(it.lat, it.lng) }
                ?: firstStop?.second?.let { IndiaZonePolygons.primaryZoneFor(it.lat, it.lng) }
            return ZoneCoverageResult.Issue.NoZonesDownloaded(suggestedZone = suggested)
        }

        val originCandidates = origin?.let { IndiaZonePolygons.zonesFor(it.lat, it.lng) }
        val downloadedOriginZones = originCandidates?.filter { it in downloadedZones }
        if (originCandidates != null && downloadedOriginZones != null && downloadedOriginZones.isEmpty()) {
            return ZoneCoverageResult.Issue.OriginOutsideDownloadedZones(
                originZone = originCandidates.firstOrNull(),
            )
        }

        if (stops.isEmpty()) {
            val activeZone = downloadedOriginZones?.firstOrNull() ?: downloadedZones.first()
            return ZoneCoverageResult.Covered(activeZone)
        }

        val stopZoneMatches = stops.mapIndexed { idx, (name, point) ->
            val allZones = IndiaZonePolygons.zonesFor(point.lat, point.lng)
            val downloadedMatches = allZones.filter { it in downloadedZones }
            Triple(idx, name.ifBlank { "Destination" }, allZones to downloadedMatches)
        }

        for ((idx, name, pair) in stopZoneMatches) {
            val (allZones, downloadedMatches) = pair
            if (downloadedMatches.isEmpty()) {
                return ZoneCoverageResult.Issue.DestinationOutsideDownloadedZones(
                    stopIndex = idx,
                    stopName = name,
                    destinationZone = allZones.firstOrNull(),
                )
            }
        }

        // Single-zone invariant: all stops (and origin, if known) must share at least one downloaded zone.
        var commonZones: Set<IndiaZone> = downloadedOriginZones?.toSet() ?: downloadedZones
        for ((_, name, pair) in stopZoneMatches) {
            val (_, stopDownloaded) = pair
            val next = commonZones intersect stopDownloaded.toSet()
            if (next.isEmpty()) {
                val referenceZone = commonZones.first()
                val targetZone = stopDownloaded.first()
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
}
