package io.github.saltmango.navbeam.system.osm

import android.database.sqlite.SQLiteDatabase
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipInputStream
import org.json.JSONObject

internal data class RemoteZoneAsset(
    val zoneId: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val version: String,
)

/**
 * Validates release manifests, SHA-256 digests, PMTiles v3 and offline `.poi` headers,
 * BRouter `.rd5` index/CRC structures, and `.zip` bundle extraction for offline India zones.
 */
internal object OfflineMapValidator {
    const val MAX_BUNDLE_BYTES: Long = 2L * 1024L * 1024L * 1024L // GitHub Releases 2 GiB ceiling
    private const val IO_BUFFER_BYTES = 64 * 1024
    private const val RD5_HEADER_LONGS = 25
    private const val RD5_HEADER_BYTES = RD5_HEADER_LONGS * 8
    private const val RD5_TRAILER_MIN_BYTES = 112L

    private val POI_MAGIC = "mapsforge binary POI".toByteArray(Charsets.US_ASCII)
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    private val REQUIRED_POI_TABLES = setOf("metadata", "poi_categories", "poi_category_map", "poi_data")

    fun parseManifest(rawJson: String): Map<String, RemoteZoneAsset> {
        val root = JSONObject(rawJson)
        val version = root.optString("version", "").trim()
        if (version.isEmpty()) {
            throw IOException("Offline map manifest is missing release version.")
        }
        val zonesArray = root.optJSONArray("zones")
            ?: throw IOException("Offline map manifest is missing zones array.")

        val parsed = LinkedHashMap<String, RemoteZoneAsset>(zonesArray.length())
        for (i in 0 until zonesArray.length()) {
            val obj = zonesArray.optJSONObject(i) ?: continue
            val zoneId = obj.optString("id", "").trim()
            val fileName = obj.optString("fileName", "").trim()
            val sizeBytes = obj.optLong("sizeBytes", -1L)
            val sha256 = obj.optString("sha256", "").trim().lowercase(Locale.US)
            if (zoneId.isEmpty() || fileName.isEmpty() || sizeBytes <= 0L || sizeBytes >= MAX_BUNDLE_BYTES) {
                throw IOException("Invalid zone entry in offline map manifest ($zoneId).")
            }
            if (!SHA256_HEX_REGEX.matches(sha256)) {
                throw IOException("Offline map manifest has invalid SHA-256 checksum for $zoneId.")
            }
            parsed[zoneId] = RemoteZoneAsset(
                zoneId = zoneId,
                fileName = fileName,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                version = version,
            )
        }
        return parsed
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(IO_BUFFER_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(file: File, expectedHex: String): Boolean {
        val normalized = expectedHex.trim().lowercase(Locale.US)
        if (!SHA256_HEX_REGEX.matches(normalized) || !file.isFile) return false
        val actual = sha256Hex(file)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.US_ASCII),
            normalized.toByteArray(Charsets.US_ASCII),
        )
    }

    fun validateZipHeader(file: File) {
        val header = readHeaderBytes(file, ZIP_MAGIC.size)
        if (!header.contentEquals(ZIP_MAGIC)) {
            throw IOException("Invalid ZIP archive header (${file.name}).")
        }
    }

    /** Checks the fixed PMTiles v3 header before native code reads any directory or tile. */
    fun validateMapFile(file: File) {
        val headerSize = 127
        val bytes = readHeaderBytes(file, headerSize)
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun invalid(reason: String): Nothing = throw IOException("Invalid PMTiles archive ($reason).")
        if (String(bytes, 0, 7, Charsets.US_ASCII) != "PMTiles" || bytes[7].toInt() != 3) {
            invalid("expected PMTiles v3")
        }
        // Only uncompressed or gzip sections and Mapbox Vector Tile payloads are supported here.
        if (bytes[97].toInt() !in 1..2 || bytes[98].toInt() !in 1..2 || bytes[99].toInt() != 1) {
            invalid("unsupported compression or tile type")
        }
        if (bytes[100].toInt() !in 0..bytes[101].toInt() || bytes[101].toInt() > 31) {
            invalid("zoom range")
        }
        val size = file.length()
        val sections = mutableListOf<LongRange>()
        // Root directory, metadata, optional leaf directories, then tile data in header order.
        for (field in listOf(8, 24, 40, 56)) {
            val offset = header.getLong(field)
            val length = header.getLong(field + 8)
            if (field == 40 && length == 0L && offset in 0L..size) continue
            if (offset < headerSize || length <= 0 || length > size - offset) invalid("section bounds")
            val end = offset + length
            if (field == 8 && end > 16_384L) invalid("root directory exceeds first 16 KiB")
            if (sections.any { offset <= it.last && end > it.first }) invalid("overlapping sections")
            sections.add(offset until end)
        }
        val metadataLength = header.getLong(32)
        if (metadataLength > 1_048_576) invalid("oversized metadata")
        RandomAccessFile(file, "r").use { input ->
            val metadata = ByteArray(metadataLength.toInt())
            input.seek(header.getLong(24))
            input.readFully(metadata)
            val json = try {
                val stream = metadata.inputStream()
                val content = if (bytes[97].toInt() == 2) GZIPInputStream(stream) else stream
                val output = content.use { readBounded(it, 1_048_576) }
                JSONObject(output.toString(Charsets.UTF_8))
            } catch (error: Exception) {
                throw IOException("Invalid PMTiles metadata.", error)
            }
            // The SDK honors a supplied TileJSON tiles array, even for a local archive.
            if (json.has("tiles") || json.optString("scheme", "xyz") != "xyz") {
                invalid("external tile template or unsupported scheme")
            }
            val layers = json.optJSONArray("vector_layers") ?: invalid("missing vector layers")
            val ids = (0 until layers.length()).mapNotNull { layers.optJSONObject(it)?.optString("id") }.toSet()
            if (!ids.containsAll(setOf("water", "transportation", "transportation_name", "place"))) {
                invalid("expected OpenMapTiles vector layers")
            }
            fun section(offset: Long, size: Long, gzip: Boolean, limit: Int): ByteArray {
                if (size !in 1L..limit.toLong()) invalid("oversized directory or tile")
                val encoded = ByteArray(size.toInt())
                input.seek(offset)
                input.readFully(encoded)
                return if (gzip) GZIPInputStream(encoded.inputStream()).use { readBounded(it, limit) }
                    else encoded
            }
            val gzipDirectory = bytes[97].toInt() == 2
            val leafOffset = header.getLong(40)
            val leafLength = header.getLong(48)
            val tileOffset = header.getLong(56)
            val tileLength = header.getLong(64)
            var directory = section(header.getLong(8), header.getLong(16), gzipDirectory, 1_048_576)
            repeat(4) {
                val entry = validatePmtilesDirectory(directory, leafLength, tileLength)
                if (entry.isLeaf) {
                    directory = section(leafOffset + entry.offset, entry.length, gzipDirectory, 1_048_576)
                } else {
                    val tile = section(tileOffset + entry.offset, entry.length, bytes[98].toInt() == 2, 16_777_216)
                    if (tile.size < 3 || tile[0].toInt() != 0x1a) invalid("vector tile payload")
                    return
                }
            }
            invalid("directory depth")
        }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            if (count > maxBytes - output.size()) throw IOException("PMTiles section exceeds maximum size.")
            output.write(buffer, 0, count)
        }
    }

    private data class PmtilesEntry(val offset: Long, val length: Long, val isLeaf: Boolean)

    private fun validatePmtilesDirectory(data: ByteArray, leafBytes: Long, tileBytes: Long): PmtilesEntry {
        val input = data.inputStream()
        fun invalid(): Nothing = throw IOException("Invalid PMTiles root directory.")
        fun varint(): Long {
            var value = 0L
            for (shift in 0..56 step 7) {
                val byte = input.read()
                if (byte < 0) invalid()
                value = value or ((byte and 0x7f).toLong() shl shift)
                if (byte and 0x80 == 0) return value
            }
            invalid()
        }
        val count = varint().takeIf { it in 1L..(input.available() / 4).toLong() }?.toInt() ?: invalid()
        var tileId = 0L
        repeat(count) { index ->
            val delta = varint()
            if (delta > Long.MAX_VALUE - tileId || index > 0 && delta == 0L) invalid()
            tileId += delta
        }
        val runs = LongArray(count) { varint() }
        val lengths = LongArray(count) { varint() }
        var previousEnd = 0L
        var first: PmtilesEntry? = null
        repeat(count) { index ->
            val encoded = varint()
            if (index == 0 && encoded == 0L) invalid()
            val offset = if (encoded == 0L) previousEnd else encoded - 1
            val isLeaf = runs[index] == 0L
            val sectionSize = if (isLeaf) leafBytes else tileBytes
            val length = lengths[index]
            if (length <= 0 || length > sectionSize - offset) invalid()
            if (index == 0) first = PmtilesEntry(offset, length, isLeaf)
            previousEnd = offset + length
        }
        if (input.available() != 0) invalid()
        return first ?: invalid()
    }


    fun validatePoiFile(
        file: File,
        sqliteTableInspector: (File) -> Set<String>? = ::defaultAndroidSqliteTables,
    ) {
        val header = readHeaderBytes(file, POI_MAGIC.size)
        if (header.contentEquals(POI_MAGIC)) return
        if (header.copyOfRange(0, SQLITE_MAGIC.size).contentEquals(SQLITE_MAGIC)) {
            val tables = sqliteTableInspector(file)
                ?: return
            if (REQUIRED_POI_TABLES.all { it in tables }) return
            throw IOException("SQLite file is missing Mapsforge POI tables (${file.name}).")
        }
        throw IOException("Invalid Mapsforge .poi file header (${file.name}).")
    }

    /**
     * Validates BRouter `.rd5` binary layout: 25 big-endian 64-bit tile offsets starting after the
     * 200-byte header, and when trailing metadata is present, CRC-32 match against the header.
     */
    fun validateRd5File(file: File) {
        if (!file.isFile) throw IOException("Missing .rd5 segment file (${file.name}).")
        val fileLength = file.length()
        if (fileLength < RD5_HEADER_BYTES) {
            throw IOException("Truncated BRouter .rd5 segment (${file.name}).")
        }

        val headerBytes = ByteArray(RD5_HEADER_BYTES)
        FileInputStream(file).use { input ->
            DataInputStream(input).readFully(headerBytes)
        }

        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
        var prevOffset = RD5_HEADER_BYTES.toLong()
        var lastOffset = prevOffset
        for (i in 0 until RD5_HEADER_LONGS) {
            val rawEntry = buf.long
            val offset = rawEntry and 0xFFFFFFFFFFFFL
            if (offset < prevOffset || offset > fileLength) {
                throw IOException("Corrupted BRouter .rd5 index table (${file.name}).")
            }
            prevOffset = offset
            if (i == RD5_HEADER_LONGS - 1) lastOffset = offset
        }

        if (fileLength > lastOffset) {
            if (fileLength < lastOffset + RD5_TRAILER_MIN_BYTES) {
                throw IOException("Truncated BRouter .rd5 metadata trailer (${file.name}).")
            }
            val crcData = FileInputStream(file).use { input ->
                input.channel.position(lastOffset + 8L)
                DataInputStream(input).readInt()
            }
            // BRouter's btools.util.Crc32.crc initializes to -1 and omits standard CRC-32 final bitwise inversion.
            val brouterCrc = CRC32().apply { update(headerBytes) }.value.toInt().inv()
            if (crcData != brouterCrc && (crcData xor 2) != brouterCrc) {
                throw IOException("BRouter .rd5 header CRC mismatch (${file.name}).")
            }
        }
    }

    fun validateFileForExtension(
        file: File,
        extension: String,
        sqliteTableInspector: (File) -> Set<String>? = ::defaultAndroidSqliteTables,
    ) {
        when (extension.lowercase(Locale.US)) {
            "pmtiles" -> validateMapFile(file)
            "poi" -> validatePoiFile(file, sqliteTableInspector)
            "rd5" -> validateRd5File(file)
            "zip" -> validateZipHeader(file)
            else -> throw IllegalArgumentException("Unsupported offline file extension: .$extension")
        }
    }

    fun extractAndValidateZoneZip(
        zipFile: File,
        zone: IndiaZone,
        stagingDir: File,
        sqliteTableInspector: (File) -> Set<String>? = ::defaultAndroidSqliteTables,
        checkCancelled: () -> Unit = {},
    ): Int {
        validateZipHeader(zipFile)
        if (stagingDir.exists() && !stagingDir.deleteRecursively()) {
            throw IOException("Could not prepare extraction staging directory.")
        }
        stagingDir.mkdirs()
        val segDir = File(stagingDir, "segments").apply { mkdirs() }
        val allowedSegments = zone.rd5Segments.toSet()

        var totalExtracted = 0L
        var extractedRd5Count = 0
        val buf = ByteArray(IO_BUFFER_BYTES)

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile), IO_BUFFER_BYTES)).use { zis ->
            while (true) {
                checkCancelled()
                val entry = zis.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val entryName = sanitizeZipEntryPath(entry.name)
                    val target: File? = when {
                        entryName == zone.mapFileName -> File(stagingDir, zone.mapFileName)
                        entryName == "${zone.id}.map" -> throw IOException(
                            "This zone bundle needs a PMTiles update. Import ${zone.mapFileName} to use the map.",
                        )
                        entryName == zone.poiFileName -> File(stagingDir, zone.poiFileName)
                        entryName == "NOTICE.txt" -> File(stagingDir, "NOTICE.txt")
                        entryName.startsWith("segments/") -> {
                            val segName = entryName.removePrefix("segments/")
                            if (segName.contains('/') || segName !in allowedSegments) {
                                throw SecurityException("Unexpected routing tile in archive: $entryName")
                            }
                            extractedRd5Count++
                            File(segDir, segName)
                        }
                        else -> throw SecurityException("Unexpected entry in archive: $entryName")
                    }

                    if (target != null) {
                        ensureCanonicalWithin(stagingDir, target)
                        target.parentFile?.mkdirs()
                        FileOutputStream(target, false).use { out ->
                            while (true) {
                                checkCancelled()
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalExtracted += n
                                if (totalExtracted > MAX_BUNDLE_BYTES) {
                                    throw IOException("Archive exceeds maximum uncompressed size limit.")
                                }
                                out.write(buf, 0, n)
                            }
                            out.flush()
                        }
                    }
                } finally {
                    zis.closeEntry()
                }
            }
        }

        val mapFile = File(stagingDir, zone.mapFileName)
        val poiFile = File(stagingDir, zone.poiFileName)
        if (!mapFile.isFile || mapFile.length() == 0L) {
            throw IOException("Archive is missing ${zone.mapFileName}.")
        }
        if (!poiFile.isFile || poiFile.length() == 0L) {
            throw IOException("Archive is missing ${zone.poiFileName}.")
        }

        validateMapFile(mapFile)
        validatePoiFile(poiFile, sqliteTableInspector)
        segDir.listFiles()?.forEach { segFile ->
            if (segFile.isFile) validateRd5File(segFile)
        }
        return extractedRd5Count
    }

    fun ensureCanonicalWithin(base: File, target: File) {
        val basePath = base.canonicalPath
        val targetPath = target.canonicalPath
        if (targetPath != basePath && !targetPath.startsWith("$basePath${File.separator}")) {
            throw SecurityException("Invalid offline map storage path.")
        }
    }

    private fun sanitizeZipEntryPath(rawName: String): String {
        val normalized = rawName.removePrefix("./").trim()
        if (normalized.isEmpty() ||
            normalized.startsWith("/") ||
            normalized.contains('\\') ||
            normalized.split('/').any { it == ".." || it.isEmpty() }
        ) {
            throw SecurityException("Unsafe archive entry path: $rawName")
        }
        return normalized
    }

    private fun readHeaderBytes(file: File, count: Int): ByteArray {
        if (!file.isFile) throw IOException("File does not exist (${file.name}).")
        if (file.length() < count) throw IOException("File is too small or empty (${file.name}).")
        val buf = ByteArray(count)
        FileInputStream(file).use { input ->
            DataInputStream(input).readFully(buf)
        }
        return buf
    }

    fun defaultAndroidSqliteTables(file: File): Set<String>? {
        val db = try {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Exception) {
            throw IOException("Corrupted Mapsforge POI SQLite database (${file.name}).", e)
        } ?: return null
        return try {
            val tables = LinkedHashSet<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    tables.add(cursor.getString(0))
                }
            }
            tables
        } catch (e: Exception) {
            throw IOException("Invalid Mapsforge POI SQLite database (${file.name}).", e)
        } finally {
            db.close()
        }
    }
}
