package io.github.saltmango.navbeam.core

/**
 * Selectable map and routing provider mode configured in Menu settings.
 *
 * Each Google-backed mode ([DIRECTIONS], [ROUTES]) stores its own encrypted API key.
 * [OSM] is reserved for keyless OpenStreetMap tiles and open routing.
 */
enum class MapProviderMode(
    val prefValue: String,
    val displayName: String,
    val shortName: String,
    val requiresGoogleKey: Boolean,
    val isAvailable: Boolean,
) {
    DIRECTIONS(
        prefValue = "directions",
        displayName = "Directions API",
        shortName = "Directions",
        requiresGoogleKey = true,
        isAvailable = true,
    ),
    ROUTES(
        prefValue = "routes",
        displayName = "Routes API",
        shortName = "Routes",
        requiresGoogleKey = true,
        isAvailable = true,
    ),
    OSM(
        prefValue = "osm",
        displayName = "OpenStreetMap",
        shortName = "OSM",
        requiresGoogleKey = false,
        isAvailable = false,
    );

    companion object {
        fun fromPref(value: String?): MapProviderMode =
            entries.firstOrNull { it.prefValue.equals(value?.trim(), ignoreCase = true) }
                ?: DIRECTIONS

        fun fromShortName(label: String): MapProviderMode =
            entries.firstOrNull { it.shortName == label || it.displayName == label }
                ?: DIRECTIONS
    }
}
