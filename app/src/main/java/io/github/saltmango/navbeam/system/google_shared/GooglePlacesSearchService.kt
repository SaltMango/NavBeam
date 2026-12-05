package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompleteSessionToken
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.core.map.MapKeyStore
import io.github.saltmango.navbeam.nav.data.AndroidGeocoder
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.data.PlacesSearchService
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Binds Places requests and the cached SDK client to one Google key. */
internal class GooglePlacesSearchService(
    private val appContext: Context,
    private val mode: MapProviderMode,
    private val keys: MapKeyStore,
    private val dispatchers: AppDispatchers,
) : PlacesSearchService {
    private var active = false

    @Synchronized
    fun activate() {
        active = true
    }

    @Synchronized
    fun release() {
        active = false
        cachedKey = null
        cachedClient = null
        sessionToken = null
        // The registry releases this client before activating another Google key.
        MapsKeyManager.releasePlaces()
    }

    private companion object {
        const val TAG = "PlacesSearchService"
    }

    private var cachedKey: String? = null
    private var cachedClient: PlacesClient? = null
    private var sessionToken: AutocompleteSessionToken? = null

    @Synchronized
    private fun currentSessionToken(): AutocompleteSessionToken =
        sessionToken ?: AutocompleteSessionToken.newInstance().also { sessionToken = it }

    @Synchronized
    private fun consumeSessionToken(): AutocompleteSessionToken? =
        sessionToken.also { sessionToken = null }

    @Synchronized
    private fun clientAndModeError(): Pair<PlacesClient?, String?> {
        if (!active) return null to "Search unavailable."
        val key = keys.getKey()
        if (key.isBlank()) {
            return null to "${mode.displayName} key missing. Add it in Menu settings."
        }
        if (cachedClient == null || cachedKey != key) {
            MapsKeyManager.applyKey(appContext, key)
            if (!Places.isInitialized()) {
                return null to "Search unavailable. Please check your network and API key."
            }
            cachedClient = Places.createClient(appContext)
            cachedKey = key
            sessionToken = null
        }
        return cachedClient to null
    }

    override suspend fun searchPredictions(query: String): PlacesSearchResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            synchronized(this) { sessionToken = null }
            return PlacesSearchResult.Success(emptyList())
        }
        val (client, err) = clientAndModeError()
        if (client == null) {
            return PlacesSearchResult.Error(err ?: "Search unavailable.")
        }
        val token = currentSessionToken()
        val request = FindAutocompletePredictionsRequest.builder()
            .setQuery(trimmed)
            .setSessionToken(token)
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
        val (client, _) = clientAndModeError()
        client ?: return null
        val fields = listOf(
            Place.Field.LOCATION,
            Place.Field.DISPLAY_NAME,
            Place.Field.FORMATTED_ADDRESS,
        )
        val token = consumeSessionToken()
        val request = FetchPlaceRequest.builder(placeId, fields)
            .apply { if (token != null) setSessionToken(token) }
            .build()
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
        if (!RouterSupport.isValidPoint(GeoPoint(lat, lng))) return null
        return try {
            AndroidGeocoder.reverse(appContext, lat, lng, dispatchers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Android reverse geocoding failed")
            null
        }
    }
}
