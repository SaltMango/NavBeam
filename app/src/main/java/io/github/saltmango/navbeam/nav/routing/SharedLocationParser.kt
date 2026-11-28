package io.github.saltmango.navbeam.nav.routing

/** Coordinate-first destination representation for route planning. */
data class SharedLocation(
    val name: String,
    val lat: Double,
    val lng: Double,
)

/** Parses incoming shared URLs or `geo:` URIs into a [SharedLocation] pin. */
object SharedLocationParser {
    fun parseSharedText(text: String): SharedLocation? {
        val coords = LocationParser.extractCoords(text) ?: return null
        return SharedLocation(
            name = "Shared location",
            lat = coords.first,
            lng = coords.second,
        )
    }
}
