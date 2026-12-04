package io.github.saltmango.navbeam.nav.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.routing.RouterSupport
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class GeocoderCandidate(
    val primaryText: String,
    val secondaryText: String,
    val lat: Double,
    val lng: Double,
)

/** Uses the async platform API when available and keeps legacy calls on I/O. */
internal object AndroidGeocoder {
    private const val MAX_GEOCODER_RESULTS = 5
    private val GEOCODER_TIMEOUT = 4.seconds

    fun addressToCandidate(address: Address): GeocoderCandidate? {
        if (!address.hasLatitude() || !address.hasLongitude()) return null
        val lat = address.latitude
        val lng = address.longitude
        if (!RouterSupport.isValidPoint(GeoPoint(lat, lng))) return null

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

    suspend fun forward(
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

    suspend fun reverse(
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
