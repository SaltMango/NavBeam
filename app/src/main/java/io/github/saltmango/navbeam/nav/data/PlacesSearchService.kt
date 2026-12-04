package io.github.saltmango.navbeam.nav.data

import io.github.saltmango.navbeam.nav.routing.SharedLocation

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
