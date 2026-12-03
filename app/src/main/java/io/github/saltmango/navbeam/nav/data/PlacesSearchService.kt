package io.github.saltmango.navbeam.nav.data

import android.content.Context
import android.location.Geocoder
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
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

data class PlacePrediction(
    val placeId: String,
    val primaryText: String,
    val secondaryText: String,
)

sealed interface PlacesSearchResult {
    data class Success(val predictions: List<PlacePrediction>) : PlacesSearchResult
    data class Error(val message: String) : PlacesSearchResult
}

interface PlacesSearchService {
    suspend fun searchPredictions(query: String): PlacesSearchResult
    suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation?
    suspend fun reverseGeocode(lat: Double, lng: Double): String?
}

/**
 * Google Places autocomplete/details client paired with Android [Geocoder] reverse lookup.
 */
class AndroidPlacesSearchService(
    context: Context,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val offlinePoiSearchService: OfflinePoiSearchService? = null,
    private val modeProvider: () -> MapProviderMode = { MapsKeyManager.activeMode(context.applicationContext) },
) : PlacesSearchService {
    private val appContext = context.applicationContext
    private var cachedKey: String? = null
    private var cachedClient: PlacesClient? = null

    private fun clientAndModeError(): Pair<PlacesClient?, String?> {
        val mode = modeProvider()
        if (!mode.requiresGoogleKey) {
            return null to "${mode.displayName} search unavailable."
        }
        val key = MapsKeyManager.getKey(appContext, mode)
        if (key.isBlank()) {
            return null to "${mode.displayName} key missing. Add it in Menu settings."
        }
        if (cachedClient == null || cachedKey != key) {
            MapsKeyManager.applyKey(appContext)
            if (!Places.isInitialized()) {
                return null to "Search unavailable. Please check your network and API key."
            }
            cachedClient = Places.createClient(appContext)
            cachedKey = key
        }
        return cachedClient to null
    }

    override suspend fun searchPredictions(query: String): PlacesSearchResult {
        if (query.isBlank()) return PlacesSearchResult.Success(emptyList())
        if (modeProvider() == MapProviderMode.OSM) {
            return offlinePoiSearchService?.searchPredictions(query)
                ?: PlacesSearchResult.Error("Offline POI search is unavailable.")
        }
        val (client, err) = clientAndModeError()
        if (client == null) {
            return PlacesSearchResult.Error(err ?: "Search unavailable.")
        }
        val request = FindAutocompletePredictionsRequest.builder()
            .setQuery(query)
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

    override suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? {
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

    @Suppress("DEPRECATION")
    override suspend fun reverseGeocode(lat: Double, lng: Double): String? = withContext(dispatchers.io) {
        if (modeProvider() == MapProviderMode.OSM) {
            return@withContext offlinePoiSearchService?.reverseGeocode(lat, lng)
        }
        runCatching {
            val geocoder = Geocoder(appContext, Locale.getDefault())
            val addresses = geocoder.getFromLocation(lat, lng, 1)
            addresses?.firstOrNull()?.let { addr ->
                val street = addr.thoroughfare ?: addr.featureName
                val city = addr.locality ?: addr.subAdminArea
                if (street != null && city != null) "$street, $city" else street ?: city
            }
        }.getOrNull()
    }

    private companion object {
        const val TAG = "PlacesSearchService"
    }
}
