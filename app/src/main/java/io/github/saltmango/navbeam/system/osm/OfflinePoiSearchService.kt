package io.github.saltmango.navbeam.system.osm

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.nav.data.PlacePrediction
import io.github.saltmango.navbeam.nav.data.PlacesSearchResult
import io.github.saltmango.navbeam.nav.offline.InstalledZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneCoverageValidator
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import java.io.File
import java.util.Locale
import kotlinx.coroutines.withContext

/**
 * Lightweight read-only SQLite interface for Mapsforge `.poi` databases,
 * enabling offline deterministic unit tests without Android framework SQLite.
 */
interface PoiDatabase : AutoCloseable {
    fun tableNames(): Set<String>
    fun columnNames(table: String): Set<String>
    fun query(sql: String, selectionArgs: Array<String>): List<Array<String?>>
}

internal data class ParsedPoiMatch(
    val poiId: Long,
    val zone: InstalledZone,
    val name: String,
    val secondary: String,
    val lat: Double,
    val lng: Double,
    val score: Int,
)

/**
 * Offline place autocomplete, coordinate resolution, and reverse geocoding backed by
 * downloaded Mapsforge `.poi` SQLite databases in [OfflineZoneStore].
 */
class OfflinePoiSearchService(
    private val zoneStore: OfflineZoneStore,
    private val dispatchers: AppDispatchers = AppDispatchers,
    private val biasLocationProvider: () -> GeoPoint? = { null },
    private val databaseOpener: (File) -> PoiDatabase = ::defaultAndroidPoiDatabase,
) {
    suspend fun searchPredictions(query: String): PlacesSearchResult = withContext(dispatchers.io) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext PlacesSearchResult.Success(emptyList())

        val zones = zoneStore.downloadedZones.value
        if (zones.isEmpty()) {
            return@withContext PlacesSearchResult.Error(
                "Download an offline map zone in Offline Maps to search places.",
            )
        }

        val bias = biasLocationProvider()
        val matches = ArrayList<ParsedPoiMatch>()
        var hadReadablePoiFile = false

        for (zone in zones) {
            val poiFile = zoneStore.poiFileFor(zone.key) ?: continue
            if (!poiFile.isFile || poiFile.length() == 0L) continue
            try {
                databaseOpener(poiFile).use { db ->
                    val schema = detectSchema(db) ?: return@use
                    hadReadablePoiFile = true
                    matches += searchZoneDatabase(db, schema, zone, trimmed, bias)
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "POI search failed for ${zone.key.value}: ${e.message}")
            }
        }

        if (!hadReadablePoiFile) {
            return@withContext PlacesSearchResult.Error(
                "Offline POI index unavailable. Re-download or import a valid .poi file.",
            )
        }

        val sorted = matches
            .sortedWith(
                compareByDescending<ParsedPoiMatch> { it.score }
                    .thenBy { match ->
                        if (bias != null) {
                            GeoPoint.distMeters(bias, GeoPoint(match.lat, match.lng))
                        } else {
                            0.0
                        }
                    }
                    .thenBy { it.name.length },
            )
            .take(MAX_RESULTS)
            .map { match ->
                PlacePrediction(
                    placeId = encodePlaceId(match.zone.key, match.poiId),
                    primaryText = match.name,
                    secondaryText = match.secondary,
                )
            }

        PlacesSearchResult.Success(sorted)
    }

    suspend fun fetchPlaceLocation(placeId: String, fallbackName: String): SharedLocation? =
        withContext(dispatchers.io) {
            val (zoneKey, poiId) = decodePlaceId(placeId) ?: return@withContext null
            val poiFile = zoneStore.poiFileFor(zoneKey) ?: return@withContext null
            if (!poiFile.isFile || poiFile.length() == 0L) return@withContext null

            try {
                databaseOpener(poiFile).use { db ->
                    val schema = detectSchema(db) ?: return@withContext null
                    val sql = """
                        SELECT d.data, ${schema.latExpr}, ${schema.lonExpr}
                        FROM poi_data d
                        JOIN poi_index idx ON idx.id = d.id
                        WHERE d.id = ?
                        LIMIT 1
                    """.trimIndent()
                    val rows = db.query(sql, arrayOf(poiId.toString()))
                    val row = rows.firstOrNull() ?: return@withContext null
                    val tags = parsePoiTags(row.getOrNull(0).orEmpty())
                    val lat = row.getOrNull(1)?.toDoubleOrNull() ?: return@withContext null
                    val lng = row.getOrNull(2)?.toDoubleOrNull() ?: return@withContext null
                    if (!isValidCoordinate(lat, lng)) return@withContext null
                    val resolvedName = (extractDisplayName(tags) ?: extractAddressLabel(tags))
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackName.ifBlank { "Selected place" }
                    SharedLocation(resolvedName, lat, lng)
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "POI detail lookup failed for $placeId: ${e.message}")
                null
            }
        }

    suspend fun reverseGeocode(lat: Double, lng: Double): String? = withContext(dispatchers.io) {
        if (!isValidCoordinate(lat, lng)) return@withContext null
        val downloaded = zoneStore.downloadedZones.value
        if (downloaded.isEmpty()) return@withContext null

        val candidateZones = downloaded
            .filter { ZoneCoverageValidator.zoneContains(it.toDescriptor(), lat, lng) }
            .ifEmpty { downloaded.toList() }

        val target = GeoPoint(lat, lng)
        var bestLabel: String? = null
        var bestDistance = Double.MAX_VALUE

        for (zone in candidateZones) {
            val poiFile = zoneStore.poiFileFor(zone.key) ?: continue
            if (!poiFile.isFile || poiFile.length() == 0L) continue
            try {
                databaseOpener(poiFile).use { db ->
                    val schema = detectSchema(db) ?: return@use
                    val minLat = (lat - REVERSE_DELTA_DEG).coerceAtLeast(-90.0)
                    val maxLat = (lat + REVERSE_DELTA_DEG).coerceAtMost(90.0)
                    val minLon = (lng - REVERSE_DELTA_DEG).coerceAtLeast(-180.0)
                    val maxLon = (lng + REVERSE_DELTA_DEG).coerceAtMost(180.0)

                    val whereBox = if (schema.isPointIndex) {
                        "idx.lat BETWEEN ? AND ? AND idx.lon BETWEEN ? AND ?"
                    } else {
                        "idx.minLat <= ? AND idx.maxLat >= ? AND idx.minLon <= ? AND idx.maxLon >= ?"
                    }
                    val args = if (schema.isPointIndex) {
                        arrayOf(minLat.toString(), maxLat.toString(), minLon.toString(), maxLon.toString())
                    } else {
                        arrayOf(maxLat.toString(), minLat.toString(), maxLon.toString(), minLon.toString())
                    }

                    val sql = """
                        SELECT d.data, ${schema.latExpr}, ${schema.lonExpr}
                        FROM poi_index idx
                        JOIN poi_data d ON d.id = idx.id
                        WHERE $whereBox
                        LIMIT 40
                    """.trimIndent()

                    for (row in db.query(sql, args)) {
                        val pLat = row.getOrNull(1)?.toDoubleOrNull() ?: continue
                        val pLng = row.getOrNull(2)?.toDoubleOrNull() ?: continue
                        if (!isValidCoordinate(pLat, pLng)) continue
                        val tags = parsePoiTags(row.getOrNull(0).orEmpty())
                        val name = extractDisplayName(tags) ?: extractAddressLabel(tags) ?: continue
                        val dist = GeoPoint.distMeters(target, GeoPoint(pLat, pLng))
                        if (dist < bestDistance) {
                            bestDistance = dist
                            val city = tags["addr:city"] ?: tags["addr:suburb"] ?: tags["is_in:city"]
                            bestLabel = if (!city.isNullOrBlank() && !city.equals(name, ignoreCase = true)) {
                                "$name, $city"
                            } else {
                                name
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "Reverse geocode query failed for ${zone.key.value}: ${e.message}")
            }
        }

        bestLabel
    }

    private fun searchZoneDatabase(
        db: PoiDatabase,
        schema: PoiSchema,
        zone: InstalledZone,
        query: String,
        bias: GeoPoint?,
    ): List<ParsedPoiMatch> {
        val tokens = query.split(WHITESPACE_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_QUERY_TOKENS)
        if (tokens.isEmpty()) return emptyList()

        val rawRows = if (schema.hasFts) {
            val ftsQuery = buildFtsMatchQuery(tokens)
            val ftsRows = if (ftsQuery != null) {
                runCatching {
                    val sql = """
                        SELECT d.id, d.data, ${schema.latExpr}, ${schema.lonExpr}
                        FROM poi_data_fts fts
                        JOIN poi_data d ON d.id = fts.rowid
                        JOIN poi_index idx ON idx.id = d.id
                        WHERE poi_data_fts MATCH ?
                        LIMIT $MAX_CANDIDATES_PER_ZONE
                    """.trimIndent()
                    db.query(sql, arrayOf(ftsQuery))
                }.getOrNull()
            } else {
                null
            }
            ftsRows ?: queryViaLike(db, schema, tokens)
        } else {
            queryViaLike(db, schema, tokens)
        }

        val queryLower = query.lowercase(Locale.US)
        val tokenLowers = tokens.map { it.lowercase(Locale.US) }
        val results = ArrayList<ParsedPoiMatch>(rawRows.size)

        for (row in rawRows) {
            val id = row.getOrNull(0)?.toLongOrNull() ?: continue
            val rawData = row.getOrNull(1).orEmpty()
            val lat = row.getOrNull(2)?.toDoubleOrNull() ?: continue
            val lng = row.getOrNull(3)?.toDoubleOrNull() ?: continue
            if (!isValidCoordinate(lat, lng)) continue

            val tags = parsePoiTags(rawData)
            val displayName = extractDisplayName(tags)
                ?: extractAddressLabel(tags)
                ?: fallbackCategoryLabel(tags)
                ?: continue
            val nameLower = displayName.lowercase(Locale.US)
            val fullDataLower = rawData.lowercase(Locale.US)
            if (tokenLowers.any { tok -> !fullDataLower.contains(tok) }) continue

            val score = scoreMatch(nameLower, queryLower, tokenLowers, bias, lat, lng)
            val secondary = buildSecondaryText(tags, displayName, zone)
            results += ParsedPoiMatch(
                poiId = id,
                zone = zone,
                name = displayName,
                secondary = secondary,
                lat = lat,
                lng = lng,
                score = score,
            )
        }
        return results
    }

    private fun queryViaLike(
        db: PoiDatabase,
        schema: PoiSchema,
        tokens: List<String>,
    ): List<Array<String?>> {
        val clauses = tokens.joinToString(" AND ") { "d.data LIKE ? ESCAPE '\\'" }
        val args = tokens.map { "%${escapeSqlLike(it)}%" }.toTypedArray()
        val sql = """
            SELECT d.id, d.data, ${schema.latExpr}, ${schema.lonExpr}
            FROM poi_data d
            JOIN poi_index idx ON idx.id = d.id
            WHERE $clauses
            LIMIT $MAX_CANDIDATES_PER_ZONE
        """.trimIndent()
        return db.query(sql, args)
    }

    private data class PoiSchema(
        val isPointIndex: Boolean,
        val hasFts: Boolean,
    ) {
        val latExpr: String
            get() = if (isPointIndex) "idx.lat" else "((idx.minLat + idx.maxLat) * 0.5)"
        val lonExpr: String
            get() = if (isPointIndex) "idx.lon" else "((idx.minLon + idx.maxLon) * 0.5)"
    }

    private fun detectSchema(db: PoiDatabase): PoiSchema? {
        val tables = db.tableNames()
        if ("poi_data" !in tables || "poi_index" !in tables) return null
        val indexCols = db.columnNames("poi_index").map { it.lowercase(Locale.US) }.toSet()
        val isPoint = "lat" in indexCols && "lon" in indexCols
        val isRTree = "minlat" in indexCols && "maxlat" in indexCols && "minlon" in indexCols && "maxlon" in indexCols
        if (!isPoint && !isRTree) return null
        return PoiSchema(isPointIndex = isPoint, hasFts = "poi_data_fts" in tables)
    }

    internal companion object {
        private const val TAG = "OfflinePoiSearch"
        private const val MAX_RESULTS = 20
        private const val MAX_CANDIDATES_PER_ZONE = 80
        private const val MAX_QUERY_TOKENS = 4
        private const val REVERSE_DELTA_DEG = 0.025
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val PLACE_ID_REGEX = Regex("^osm:([a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+):(\\d+)$")

        fun encodePlaceId(zoneKey: ZoneKey, poiId: Long): String = "osm:${zoneKey.value}:$poiId"

        fun decodePlaceId(placeId: String): Pair<ZoneKey, Long>? {
            val m = PLACE_ID_REGEX.matchEntire(placeId.trim()) ?: return null
            val key = ZoneKey.parse(m.groupValues[1]) ?: return null
            val id = m.groupValues[2].toLongOrNull() ?: return null
            return key to id
        }

        fun escapeSqlLike(token: String): String =
            token
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")

        fun buildFtsMatchQuery(tokens: List<String>): String? {
            val cleaned = tokens.mapNotNull { tok ->
                val alnum = tok.filter { it.isLetterOrDigit() }
                alnum.takeIf { it.isNotEmpty() }?.let { "$it*" }
            }
            return cleaned.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        fun parsePoiTags(rawData: String): Map<String, String> {
            if (rawData.isBlank()) return emptyMap()
            val map = LinkedHashMap<String, String>()
            for (line in rawData.split('\r', '\n')) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val k = line.substring(0, eq).trim()
                val v = line.substring(eq + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    map[k] = v
                }
            }
            return map
        }

        fun extractDisplayName(tags: Map<String, String>): String? =
            tags["name"]
                ?: tags["name:en"]
                ?: tags["official_name"]
                ?: tags["alt_name"]
                ?: tags["brand"]
                ?: tags["operator"]

        fun extractAddressLabel(tags: Map<String, String>): String? {
            val streetPart = listOfNotNull(
                tags["addr:housenumber"]?.takeIf { it.isNotBlank() },
                tags["addr:street"]?.takeIf { it.isNotBlank() },
            ).joinToString(" ").takeIf { it.isNotBlank() }
            val localityPart = tags["addr:suburb"]
                ?: tags["addr:neighbourhood"]
                ?: tags["addr:place"]
                ?: tags["addr:city"]
                ?: tags["addr:town"]
                ?: tags["addr:village"]
                ?: tags["is_in:city"]
            val primary = streetPart ?: localityPart ?: tags["addr:postcode"] ?: return null
            val city = tags["addr:city"] ?: tags["addr:town"] ?: tags["addr:village"] ?: tags["is_in:city"]
            return if (streetPart != null && !city.isNullOrBlank() && !streetPart.contains(city, ignoreCase = true)) {
                "$streetPart, $city"
            } else {
                primary
            }
        }

        fun fallbackCategoryLabel(tags: Map<String, String>): String? {
            val raw = tags["amenity"]
                ?: tags["tourism"]
                ?: tags["shop"]
                ?: tags["highway"]
                ?: tags["railway"]
                ?: tags["leisure"]
                ?: tags["natural"]
                ?: tags["place"]
                ?: return null
            return raw.replace('_', ' ')
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        }

        fun buildSecondaryText(tags: Map<String, String>, primary: String, zone: InstalledZone): String {
            val parts = LinkedHashSet<String>()
            val category = fallbackCategoryLabel(tags)
            if (category != null && !category.equals(primary, ignoreCase = true)) {
                parts.add(category)
            }
            val street = listOfNotNull(
                tags["addr:housenumber"]?.takeIf { it.isNotBlank() },
                tags["addr:street"]?.takeIf { it.isNotBlank() },
            ).joinToString(" ").takeIf { it.isNotBlank() } ?: tags["addr:suburb"]
            if (!street.isNullOrBlank() && !primary.contains(street, ignoreCase = true)) {
                parts.add(street)
            }
            val city = tags["addr:city"] ?: tags["addr:town"] ?: tags["addr:village"] ?: tags["is_in:city"]
            if (!city.isNullOrBlank() && !primary.contains(city, ignoreCase = true)) {
                parts.add(city)
            }
            val postcode = tags["addr:postcode"]
            if (!postcode.isNullOrBlank() && !primary.contains(postcode, ignoreCase = true)) {
                parts.add(postcode)
            }
            if (parts.isEmpty()) {
                parts.add(zone.name)
            }
            return parts.joinToString(" · ")
        }

        fun scoreMatch(
            nameLower: String,
            queryLower: String,
            tokenLowers: List<String>,
            bias: GeoPoint?,
            lat: Double,
            lng: Double,
        ): Int {
            var score = when {
                nameLower == queryLower -> 1_000
                nameLower.startsWith(queryLower) -> 700
                nameLower.contains(queryLower) -> 500
                tokenLowers.all { nameLower.contains(it) } -> 350
                else -> 100
            }
            if (bias != null) {
                val distKm = GeoPoint.distMeters(bias, GeoPoint(lat, lng)) / 1000.0
                score -= distKm.toInt().coerceAtMost(90)
            }
            return score
        }

        private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
            lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

        fun defaultAndroidPoiDatabase(file: File): PoiDatabase {
            val db = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            return object : PoiDatabase {
                override fun tableNames(): Set<String> {
                    val out = LinkedHashSet<String>()
                    db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                        while (c.moveToNext()) {
                            c.getString(0)?.let(out::add)
                        }
                    }
                    return out
                }

                override fun columnNames(table: String): Set<String> {
                    val safeTable = table.filter { it.isLetterOrDigit() || it == '_' }
                    val out = LinkedHashSet<String>()
                    db.rawQuery("PRAGMA table_info($safeTable)", null).use { c ->
                        val nameIdx = c.getColumnIndex("name").takeIf { it >= 0 } ?: 1
                        while (c.moveToNext()) {
                            c.getString(nameIdx)?.let(out::add)
                        }
                    }
                    return out
                }

                override fun query(sql: String, selectionArgs: Array<String>): List<Array<String?>> {
                    val out = ArrayList<Array<String?>>()
                    db.rawQuery(sql, selectionArgs).use { c ->
                        val cols = c.columnCount
                        while (c.moveToNext()) {
                            val row = arrayOfNulls<String>(cols)
                            for (i in 0 until cols) {
                                row[i] = when (c.getType(i)) {
                                    Cursor.FIELD_TYPE_NULL -> null
                                    Cursor.FIELD_TYPE_INTEGER -> c.getLong(i).toString()
                                    Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i).toString()
                                    Cursor.FIELD_TYPE_STRING -> c.getString(i)
                                    else -> null
                                }
                            }
                            out.add(row)
                        }
                    }
                    return out
                }

                override fun close() {
                    db.close()
                }
            }
        }
    }
}
