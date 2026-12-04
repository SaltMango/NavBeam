package io.github.saltmango.navbeam.system.osm

import android.content.Context
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.nav.data.AndroidGeocoder
import io.github.saltmango.navbeam.nav.data.GeocoderCandidate
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.routing.LocationParser
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** Combines offline POIs, direct coordinates, and Android address lookup. */
internal class OsmPlacesSearchService(
    private val offlinePoiSearchService: OfflinePoiSearchService,
    private val forwardGeocoder: suspend (String) -> List<GeocoderCandidate>,
    private val reverseGeocoder: suspend (Double, Double) -> String?,
) : PlacesSearchService {

    constructor(context: Context, dispatchers: AppDispatchers, offlinePoiSearchService: OfflinePoiSearchService) :
        this(
            offlinePoiSearchService,
            { query -> AndroidGeocoder.forward(context, query, dispatchers) },
            { lat, lng -> AndroidGeocoder.reverse(context, lat, lng, dispatchers) },
        )

    override suspend fun searchPredictions(query: String): PlacesSearchResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return PlacesSearchResult.Success(emptyList())
        return searchOsmHybrid(trimmed)
    }

    private suspend fun searchOsmHybrid(query: String): PlacesSearchResult {
        val directCoords = parseDirectCoordinates(query)
        val directPrediction = directCoords?.let { (lat, lng) ->
            val coordLabel = "%.5f, %.5f".format(Locale.US, lat, lng)
            PlacePrediction(
                placeId = encodeGeoPlaceId(lat, lng),
                primaryText = coordLabel,
                secondaryText = "Coordinates · Offline pin",
            )
        }

        val poiOutcome = offlinePoiSearchService.searchPredictions(query)
        val poiPredictions = (poiOutcome as? PlacesSearchResult.Success)?.predictions.orEmpty()
        val poiError = (poiOutcome as? PlacesSearchResult.Error)?.message

        // Supplement offline .poi hits with Android's built-in Geocoder for street/PIN addresses when online.
        val geocoderCandidates = if (
            directPrediction == null &&
            query.length >= MIN_GEOCODER_QUERY_LEN &&
            poiPredictions.size < HYBRID_POI_SUFFICIENT_COUNT
        ) {
            runCatching { forwardGeocoder(query) }
                .onFailure {
                    if (it is CancellationException) throw it
                    AppLog.w(TAG, "Android Geocoder lookup failed: ${it.message}")
                }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val merged = ArrayList<PlacePrediction>(poiPredictions.size + geocoderCandidates.size + 1)
        val seenKeys = HashSet<String>()

        fun addUnique(prediction: PlacePrediction) {
            val key = "${prediction.primaryText.lowercase(Locale.US)}|${prediction.secondaryText.lowercase(Locale.US)}"
            if (seenKeys.add(key)) {
                merged.add(prediction)
            }
        }

        directPrediction?.let(::addUnique)
        poiPredictions.forEach(::addUnique)
        geocoderCandidates.forEach { cand ->
            if (isValidCoordinate(cand.lat, cand.lng) && cand.primaryText.isNotBlank()) {
                addUnique(
                    PlacePrediction(
                        placeId = encodeGeoPlaceId(cand.lat, cand.lng),
                        primaryText = cand.primaryText,
                        secondaryText = cand.secondaryText.ifBlank { "Address" },
                    )
                )
            }
        }

        if (merged.isNotEmpty()) {
            return PlacesSearchResult.Success(merged.take(MAX_HYBRID_RESULTS))
        }
        if (poiError != null) {
            return PlacesSearchResult.Error(poiError)
        }
        return PlacesSearchResult.Success(emptyList())
    }

    override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? {
        decodeGeoPlaceId(placeId)?.let { (lat, lng) ->
            return SharedLocation(
                name = fallbackName.ifBlank { "Selected address" },
                lat = lat,
                lng = lng,
            )
        }
        return offlinePoiSearchService.fetchPlaceLocation(placeId, fallbackName)
    }

    override suspend fun reverseGeocode(lat: Double, lng: Double): String? {
        if (!isValidCoordinate(lat, lng)) return null
        val offlineLabel = offlinePoiSearchService.reverseGeocode(lat, lng)
        if (!offlineLabel.isNullOrBlank()) return offlineLabel
        return runCatching { reverseGeocoder(lat, lng) }
            .onFailure {
                if (it is CancellationException) throw it
                AppLog.w(TAG, "Android reverse geocoding failed: ${it.message}")
            }
            .getOrNull()
    }

    internal companion object {
        private const val TAG = "PlacesSearchService"
        private const val MIN_GEOCODER_QUERY_LEN = 3
        private const val HYBRID_POI_SUFFICIENT_COUNT = 5
        private const val MAX_HYBRID_RESULTS = 20

        private val RAW_COORD_REGEX = Regex("^\\s*(-?\\d{1,2}\\.\\d+)\\s*[,\\s]\\s*(-?\\d{1,3}\\.\\d+)\\s*$")
        private val GEO_PLACE_ID_REGEX = Regex("^geo:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)$")

        fun parseDirectCoordinates(query: String): Pair<Double, Double>? {
            val m = RAW_COORD_REGEX.matchEntire(query)
            if (m != null) {
                val lat = m.groupValues[1].toDoubleOrNull()
                val lng = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
                    return lat to lng
                }
            }
            return LocationParser.extractCoords(query)
        }

        fun encodeGeoPlaceId(lat: Double, lng: Double): String =
            "geo:${"%.6f".format(Locale.US, lat)},${"%.6f".format(Locale.US, lng)}"

        fun decodeGeoPlaceId(placeId: String): Pair<Double, Double>? {
            val m = GEO_PLACE_ID_REGEX.matchEntire(placeId.trim()) ?: return null
            val lat = m.groupValues[1].toDoubleOrNull() ?: return null
            val lng = m.groupValues[2].toDoubleOrNull() ?: return null
            return if (isValidCoordinate(lat, lng)) lat to lng else null
        }

        private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
            lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
    }
}
