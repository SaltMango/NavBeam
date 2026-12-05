package io.github.saltmango.navbeam.nav.offline

/**
 * Composite identifier `"{country.id}/{zone.id}"` preventing collisions when two countries
 * define zones with the same `zone.id`.
 */
data class ZoneKey(
    val countryId: String,
    val zoneId: String,
) {
    val value: String get() = "$countryId/$zoneId"

    override fun toString(): String = value

    companion object {
        fun parse(raw: String?): ZoneKey? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val slash = trimmed.indexOf('/')
            if (slash <= 0 || slash >= trimmed.lastIndex) return null
            val country = trimmed.substring(0, slash).trim()
            val zone = trimmed.substring(slash + 1).trim()
            if (country.isEmpty() || zone.isEmpty() || zone.contains('/')) return null
            return ZoneKey(country, zone)
        }
    }
}

/**
 * Geographic bounding box `[minLon, minLat, maxLon, maxLat]` in WGS-84 degrees.
 */
data class GeoBoundingBox(
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double,
) {
    fun contains(lat: Double, lng: Double): Boolean =
        lat.isFinite() &&
            lng.isFinite() &&
            lat in minLat..maxLat &&
            lng in minLon..maxLon

    val centerLat: Double get() = (minLat + maxLat) / 2.0
    val centerLng: Double get() = (minLon + maxLon) / 2.0
}

/**
 * Root catalog fetched from GitHub Releases and cached locally for offline inspection.
 */
data class OfflineCatalog(
    val schemaVersion: Int,
    val updatedAtUtc: String,
    val countries: List<OfflineCountry>,
) {
    fun allZones(): List<OfflineZone> = countries.flatMap { it.zones }

    fun findZone(key: ZoneKey): OfflineZone? =
        countries.firstOrNull { it.id == key.countryId }
            ?.zones
            ?.firstOrNull { it.id == key.zoneId }
}

data class OfflineCountry(
    val id: String,
    val name: String,
    val version: String,
    val generatedAtUtc: String,
    val zones: List<OfflineZone>,
)

data class OfflineZone(
    val id: String,
    val countryId: String,
    val countryName: String,
    val countryVersion: String,
    val name: String,
    val coverage: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val pmtilesFile: String,
    val poiFile: String,
    val rd5Count: Int,
    val bbox: GeoBoundingBox?,
) {
    val key: ZoneKey get() = ZoneKey(countryId, id)

    fun toDescriptor(): ZoneDescriptor = ZoneDescriptor(
        key = key,
        name = name,
        countryName = countryName,
        bbox = bbox,
    )
}

/**
 * Lightweight descriptor used by coverage validation and UI prompts for both catalog and
 * already-installed offline zones.
 */
data class ZoneDescriptor(
    val key: ZoneKey,
    val name: String,
    val countryName: String,
    val bbox: GeoBoundingBox?,
)

/**
 * Persisted metadata for an offline zone installed on disk under `filesDir/offline_maps/<countryId>/<zoneId>/`.
 */
data class InstalledZone(
    val key: ZoneKey,
    val countryName: String,
    val name: String,
    val coverage: String,
    val version: String,
    val sha256: String,
    val pmtilesFile: String,
    val poiFile: String,
    val rd5Count: Int,
    val bbox: GeoBoundingBox?,
    val totalBytes: Long,
    val downloadedAtMs: Long,
) {
    fun toDescriptor(): ZoneDescriptor = ZoneDescriptor(
        key = key,
        name = name,
        countryName = countryName,
        bbox = bbox,
    )
}

data class OfflineCatalogState(
    val catalog: OfflineCatalog? = null,
    val isLoading: Boolean = false,
    val isFromCache: Boolean = false,
    val errorMessage: String? = null,
)

object OfflineCatalogConfig {
    const val CATALOG_URL =
        "https://github.com/SaltMango/navbeam-maps/releases/download/catalog/catalog.json"
}
