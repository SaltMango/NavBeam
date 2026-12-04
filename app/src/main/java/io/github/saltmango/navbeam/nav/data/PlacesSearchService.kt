package io.github.saltmango.navbeam.nav.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.MapsKeyManager
import io.github.saltmango.navbeam.nav.offline.OfflinePoiSearchService
import io.github.saltmango.navbeam.nav.routing.LocationParser
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

data class PlacePrediction(
    val placeId: String,
    val primaryText: String,
    val secondaryText: String,
)

sealed interface PlacesSearchResult {
    data class Success(val predictions: List<PlacePrediction>) : PlacesSearchResult
    data class Error(val message: String) : PlacesSearchResult
}

internal data class GeocoderCandidate(
    val primaryText: String,
    val secondaryText: String,
    val lat: Double,
    val lng: Double,
)

interface PlacesSearchService {
    suspend fun searchPredictions(query: String): PlacesSearchResult
    suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation?
    suspend fun reverseGeocode(lat: Double, lng: Double): String?
}

/**
 * Google Places autocomplete/details client, or hybrid OSM local `.poi` + Android [Geocoder]
 * + direct coordinate search when [MapProviderMode.OSM] is active.
 */
class AndroidPlacesSearchService internal constructor(
    private val appContext: Context?,
    private val offlinePoiSearchService: OfflinePoiSearchService? = null,
    private val modeProvider: () -> MapProviderMode,
    private val forwardGeocoder: suspend (String) -> List<GeocoderCandidate>,
    private val reverseGeocoder: suspend (Double, Double) -> String?,
) : PlacesSearchService {

    constructor(
        context: Context,
        dispatchers: AppDispatchers = AppDispatchers,
        offlinePoiSearchService: OfflinePoiSearchService? = null,
        modeProvider: () -> MapProviderMode = { MapsKeyManager.activeMode(context.applicationContext) },
    ) : this(
        appContext = context.applicationContext,
        offlinePoiSearchService = offlinePoiSearchService,
        modeProvider = modeProvider,
        forwardGeocoder = { query -> defaultForwardGeocode(context.applicationContext, query, dispatchers) },
        reverseGeocoder = { lat, lng -> defaultReverseGeocode(context.applicationContext, lat, lng, dispatchers) },
    )

    private var cachedKey: String? = null
    private var cachedClient: PlacesClient? = null

    private fun clientAndModeError(): Pair<PlacesClient?, String?> {
        val ctx = appContext ?: return null to "Search unavailable."
        val mode = modeProvider()
        if (!mode.requiresGoogleKey) {
            return null to "${mode.displayName} search unavailable."
        }
        val key = MapsKeyManager.getKey(ctx, mode)
        if (key.isBlank()) {
            return null to "${mode.displayName} key missing. Add it in Menu settings."
        }
        if (cachedClient == null || cachedKey != key) {
            MapsKeyManager.applyKey(ctx)
            if (!Places.isInitialized()) {
                return null to "Search unavailable. Please check your network and API key."
            }
            cachedClient = Places.createClient(ctx)
            cachedKey = key
        }
        return cachedClient to null
    }

    override suspend fun searchPredictions(query: String): PlacesSearchResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return PlacesSearchResult.Success(emptyList())
        if (modeProvider() == MapProviderMode.OSM) {
            return searchOsmHybrid(trimmed)
        }
        val (client, err) = clientAndModeError()
        if (client == null) {
            return PlacesSearchResult.Error(err ?: "Search unavailable.")
        }
        val request = FindAutocompletePredictionsRequest.builder()
            .setQuery(trimmed)
            .build()
        return suspendCancellableCoroutine { cont ->
            client.findAutocompletePredictions(request)
                .addOnSuccessListener { response ->
                    val items = response.autocompletePredictions.map { pred ->
                        PlacePrediction(
                            placeId = pred.placeId,
                            primaryText = pred.getPrimaryText(null).toString(),
                            secondaryText = pred.getSecondaryText(null).toString(),
                        )
                    }
                    if (cont.isActive) cont.resume(PlacesSearchResult.Success(items))
                }
                .addOnFailureListener { exception ->
                    AppLog.e(TAG, "Prediction fetch failed", exception)
                    if (cont.isActive) {
                        cont.resume(PlacesSearchResult.Error("Search unavailable. Please check your network and API key."))
                    }
                }
        }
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

        val poiOutcome = offlinePoiSearchService?.searchPredictions(query)
        val poiPredictions = (poiOutcome as? PlacesSearchResult.Success)?.predictions.orEmpty()
        val poiError = (poiOutcome as? PlacesSearchResult.Error)?.message

        // Supplement offline .poi hits with Android's built-in Geocoder for street/PIN addresses when online.
        val geocoderCandidates = if (
            directPrediction == null &&
            query.length >= MIN_GEOCODER_QUERY_LEN &&
            poiPredictions.size < HYBRID_POI_SUFFICIENT_COUNT
        ) {
            runCatching { forwardGeocoder(query) }
                .onFailure { AppLog.w(TAG, "Android Geocoder lookup failed: ${it.message}") }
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
        if (placeId.startsWith("osm:") || modeProvider() == MapProviderMode.OSM) {
            return offlinePoiSearchService?.fetchPlaceLocation(placeId, fallbackName)
        }
        val (client, _) = clientAndModeError()
        client ?: return null
        val fields = listOf(
            Place.Field.LOCATION,
            Place.Field.DISPLAY_NAME,
            Place.Field.FORMATTED_ADDRESS,
        )
        val request = FetchPlaceRequest.newInstance(placeId, fields)
        return suspendCancellableCoroutine { cont ->
            client.fetchPlace(request)
                .addOnSuccessListener { response ->
                    val place = response.place
                    val loc = place.location
                    val resolved = if (loc != null) {
                        val name = place.displayName ?: place.formattedAddress ?: fallbackName
                        SharedLocation(name, loc.latitude, loc.longitude)
                    } else null
                    if (cont.isActive) cont.resume(resolved)
                }
                .addOnFailureListener { exception ->
                    AppLog.e(TAG, "Fetch place failed", exception)
                    if (cont.isActive) cont.resume(null)
                }
        }
    }

    override suspend fun reverseGeocode(lat: Double, lng: Double): String? {
        if (!isValidCoordinate(lat, lng)) return null
        if (modeProvider() == MapProviderMode.OSM) {
            val offlineLabel = offlinePoiSearchService?.reverseGeocode(lat, lng)
            if (!offlineLabel.isNullOrBlank()) return offlineLabel
        }
        return runCatching { reverseGeocoder(lat, lng) }.getOrNull()
    }

    internal companion object {
        private const val TAG = "PlacesSearchService"
        private const val MIN_GEOCODER_QUERY_LEN = 3
        private const val HYBRID_POI_SUFFICIENT_COUNT = 5
        private const val MAX_HYBRID_RESULTS = 20
        private const val MAX_GEOCODER_RESULTS = 5
        private val GEOCODER_TIMEOUT = 4.seconds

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

        fun addressToCandidate(address: Address): GeocoderCandidate? {
            if (!address.hasLatitude() || !address.hasLongitude()) return null
            val lat = address.latitude
            val lng = address.longitude
            if (!isValidCoordinate(lat, lng)) return null

            val street = listOfNotNull(
                address.subThoroughfare?.takeIf { it.isNotBlank() },
                address.thoroughfare?.takeIf { it.isNotBlank() },
            ).joinToString(" ").takeIf { it.isNotBlank() }

            val feature = address.featureName?.takeIf { it.isNotBlank() && it != address.subThoroughfare }
            val line0 = address.getAddressLine(0)?.trim()?.takeIf { it.isNotBlank() }
            val lineParts = line0?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

            val primary = street
                ?: feature
                ?: address.subLocality?.takeIf { it.isNotBlank() }
                ?: address.locality?.takeIf { it.isNotBlank() }
                ?: lineParts.firstOrNull()
                ?: return null

            val secondary = listOfNotNull(
                address.subLocality?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) },
                address.locality?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) },
                address.adminArea?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) },
                address.postalCode?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) },
            ).distinct().joinToString(", ")
                .ifBlank {
                    lineParts.drop(1).joinToString(", ").ifBlank { "Address" }
                }

            return GeocoderCandidate(
                primaryText = primary,
                secondaryText = secondary,
                lat = lat,
                lng = lng,
            )
        }

        private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
            lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

        private suspend fun defaultForwardGeocode(
            context: Context,
            query: String,
            dispatchers: AppDispatchers,
        ): List<GeocoderCandidate> = withTimeoutOrNull(GEOCODER_TIMEOUT) {
            if (!Geocoder.isPresent()) return@withTimeoutOrNull emptyList()
            val geocoder = Geocoder(context, Locale.getDefault())
            val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        geocoder.getFromLocationName(
                            query,
                            MAX_GEOCODER_RESULTS,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(addresses)
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(emptyList())
                                }
                            },
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                }
            } else {
                withContext(dispatchers.io) {
                    @Suppress("DEPRECATION")
                    runCatching { geocoder.getFromLocationName(query, MAX_GEOCODER_RESULTS) }.getOrNull().orEmpty()
                }
            }
            addresses.mapNotNull(::addressToCandidate)
        } ?: emptyList()

        private suspend fun defaultReverseGeocode(
            context: Context,
            lat: Double,
            lng: Double,
            dispatchers: AppDispatchers,
        ): String? = withTimeoutOrNull(GEOCODER_TIMEOUT) {
            if (!Geocoder.isPresent()) return@withTimeoutOrNull null
            val geocoder = Geocoder(context, Locale.getDefault())
            val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        geocoder.getFromLocation(
                            lat,
                            lng,
                            1,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(addresses)
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(emptyList())
                                }
                            },
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                }
            } else {
                withContext(dispatchers.io) {
                    @Suppress("DEPRECATION")
                    runCatching { geocoder.getFromLocation(lat, lng, 1) }.getOrNull().orEmpty()
                }
            }
            addresses.firstOrNull()?.let { addr ->
                val street = addr.thoroughfare ?: addr.featureName
                val city = addr.locality ?: addr.subAdminArea
                if (street != null && city != null) "$street, $city" else street ?: city
            }
        }
    }
}
