package io.github.saltmango.navbeam.nav.offline

import io.github.saltmango.navbeam.system.osm.OfflineMapValidator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfflineMapValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun vectorHeaderChecksFormatAndSectionBoundsBeforeReadingTiles() {
        val archive = tempFolder.newFile("zone.pmtiles")
        val header = OfflineMapTestFixtures.buildValidMapBytes()
        fun validate(bytes: ByteArray) {
            archive.writeBytes(bytes)
            OfflineMapValidator.validateFileForExtension(archive, "PMTILES")
        }
        validate(header)
        assertThrows(IOException::class.java) { validate(header.copyOf(126)) }
        for ((field, value) in listOf(0 to 0, 7 to 2, 97 to 0, 98 to 9, 99 to 2, 100 to 15)) {
            assertThrows(IOException::class.java) { validate(header.copyOf().also { it[field] = value.toByte() }) }
        }
        for ((field, value) in listOf(8 to -1L, 24 to 128L, 56 to Long.MAX_VALUE, 64 to 16L)) {
            val corrupt = ByteBuffer.wrap(header.copyOf()).order(ByteOrder.LITTLE_ENDIAN).putLong(field, value)
            assertThrows(IOException::class.java) { validate(corrupt.array()) }
        }
    }

    @Test
    fun rejectsRemoteTileJsonAndWrongVectorSchema() {
        val archive = tempFolder.newFile("zone.pmtiles")
        archive.writeBytes(OfflineMapTestFixtures.buildValidMapBytes(
            """{"tiles":["https://example.test/{z}/{x}/{y}.pbf"],"vector_layers":[]}""",
        ))
        assertThrows(IOException::class.java) { OfflineMapValidator.validateMapFile(archive) }
        archive.writeBytes(OfflineMapTestFixtures.buildValidMapBytes("""{"vector_layers":[{"id":"roads"}]}"""))
        assertThrows(IOException::class.java) { OfflineMapValidator.validateMapFile(archive) }
    }

    private val validPoiTables = setOf("metadata", "poi_categories", "poi_category_map", "poi_data")

    @Test
    fun parseCatalog_parsesMultiCountryCatalogWithOptionalBboxAndNormalizesChecksum() {
        val raw = OfflineMapTestFixtures.catalogJson(
            countries = listOf(
                OfflineMapTestFixtures.CatalogCountrySpec(
                    id = "india",
                    name = "India",
                    version = "india-2026-12",
                    zones = listOf(
                        OfflineMapTestFixtures.CatalogZoneSpec(
                            id = "southern-zone",
                            name = "Southern Zone",
                            coverage = "Kerala, Tamil Nadu",
                            fileName = "southern-zone.zip",
                            downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip",
                            sizeBytes = 512_000_000L,
                            sha256 = "A".repeat(64),
                            pmtilesFile = "southern-zone.pmtiles",
                            poiFile = "southern-zone.poi",
                            rd5Count = 15,
                            bbox = GeoBoundingBox(68.0, 6.5, 94.2, 20.0),
                        ),
                    ),
                ),
                OfflineMapTestFixtures.CatalogCountrySpec(
                    id = "uk",
                    name = "United Kingdom",
                    version = "uk-2026-12",
                    zones = listOf(
                        OfflineMapTestFixtures.CatalogZoneSpec(
                            id = "england-south",
                            name = "Southern England",
                            coverage = "London, Kent, Devon",
                            fileName = "england-south.zip",
                            downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/uk-2026-12/england-south.zip",
                            sizeBytes = 256_000_000L,
                            sha256 = "B".repeat(64),
                            pmtilesFile = "england-south.pmtiles",
                            poiFile = "england-south.poi",
                            rd5Count = 8,
                            bbox = null,
                        ),
                    ),
                ),
            ),
        )

        val catalog = OfflineMapValidator.parseCatalog(raw)
        assertEquals(1, catalog.schemaVersion)
        assertEquals(2, catalog.countries.size)

        val indiaZone = catalog.findZone(ZoneKey("india", "southern-zone"))!!
        assertEquals("india-2026-12", indiaZone.countryVersion)
        assertEquals("a".repeat(64), indiaZone.sha256)
        assertEquals(15, indiaZone.rd5Count)
        assertEquals(GeoBoundingBox(68.0, 6.5, 94.2, 20.0), indiaZone.bbox)

        val ukZone = catalog.findZone(ZoneKey("uk", "england-south"))!!
        assertEquals("United Kingdom", ukZone.countryName)
        assertEquals("b".repeat(64), ukZone.sha256)
        assertNull(ukZone.bbox)
    }

    @Test(expected = IOException::class)
    fun parseCatalog_rejectsUnsupportedSchemaVersion() {
        val raw = """{"schemaVersion":2,"updatedAtUtc":"2026-12-05T10:00:00Z","countries":[]}"""
        OfflineMapValidator.parseCatalog(raw)
    }

    @Test(expected = IOException::class)
    fun parseCatalog_rejectsInvalidSha256() {
        val raw = OfflineMapTestFixtures.catalogJson(
            countries = listOf(
                OfflineMapTestFixtures.CatalogCountrySpec(
                    id = "india",
                    name = "India",
                    version = "india-2026-12",
                    zones = listOf(
                        OfflineMapTestFixtures.CatalogZoneSpec(
                            id = "southern-zone",
                            name = "Southern Zone",
                            coverage = "Kerala",
                            fileName = "southern-zone.zip",
                            downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip",
                            sizeBytes = 1024L,
                            sha256 = "not-a-sha",
                            pmtilesFile = "southern-zone.pmtiles",
                            poiFile = "southern-zone.poi",
                            rd5Count = 1,
                        ),
                    ),
                ),
            ),
        )
        OfflineMapValidator.parseCatalog(raw)
    }

    @Test(expected = IOException::class)
    fun parseCatalog_rejectsOversizedBundle() {
        val raw = OfflineMapTestFixtures.catalogJson(
            countries = listOf(
                OfflineMapTestFixtures.CatalogCountrySpec(
                    id = "india",
                    name = "India",
                    version = "india-2026-12",
                    zones = listOf(
                        OfflineMapTestFixtures.CatalogZoneSpec(
                            id = "southern-zone",
                            name = "Southern Zone",
                            coverage = "Kerala",
                            fileName = "southern-zone.zip",
                            downloadUrl = "https://github.com/SaltMango/navbeam-maps/releases/download/india-2026-12/southern-zone.zip",
                            sizeBytes = OfflineMapValidator.MAX_BUNDLE_BYTES,
                            sha256 = "a".repeat(64),
                            pmtilesFile = "southern-zone.pmtiles",
                            poiFile = "southern-zone.poi",
                            rd5Count = 1,
                        ),
                    ),
                ),
            ),
        )
        OfflineMapValidator.parseCatalog(raw)
    }

    @Test(expected = IOException::class)
    fun parseCatalog_rejectsUntrustedDownloadHost() {
        val raw = OfflineMapTestFixtures.catalogJson(
            countries = listOf(
                OfflineMapTestFixtures.CatalogCountrySpec(
                    id = "india",
                    name = "India",
                    version = "india-2026-12",
                    zones = listOf(
                        OfflineMapTestFixtures.CatalogZoneSpec(
                            id = "southern-zone",
                            name = "Southern Zone",
                            coverage = "Kerala",
                            fileName = "southern-zone.zip",
                            downloadUrl = "https://evil.example.com/southern-zone.zip",
                            sizeBytes = 1024L,
                            sha256 = "a".repeat(64),
                            pmtilesFile = "southern-zone.pmtiles",
                            poiFile = "southern-zone.poi",
                            rd5Count = 1,
                        ),
                    ),
                ),
            ),
        )
        OfflineMapValidator.parseCatalog(raw)
    }

    @Test
    fun verifySha256_acceptsMatchingDigestAndRejectsTamperedContent() {
        val file = tempFolder.newFile("sample.bin")
        val data = "navbeam-offline-bundle".toByteArray()
        file.writeBytes(data)
        val expected = OfflineMapTestFixtures.sha256Hex(data)

        assertTrue(OfflineMapValidator.verifySha256(file, expected.uppercase()))
        assertFalse(OfflineMapValidator.verifySha256(file, "0".repeat(64)))
        assertFalse(OfflineMapValidator.verifySha256(File(tempFolder.root, "missing.bin"), expected))
    }

    @Test
    fun validateMapFile_checksPmtilesHeader() {
        val valid = tempFolder.newFile("valid.pmtiles")
        valid.writeBytes(OfflineMapTestFixtures.buildValidMapBytes())
        OfflineMapValidator.validateMapFile(valid)

        val invalid = tempFolder.newFile("invalid.pmtiles")
        invalid.writeBytes("not a mapsforge map".toByteArray())
        val error = runCatching { OfflineMapValidator.validateMapFile(invalid) }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test
    fun validatePoiFile_supportsLegacyMagicAndSqliteWithRequiredTables() {
        val legacy = tempFolder.newFile("legacy.poi")
        legacy.writeBytes(OfflineMapTestFixtures.buildLegacyPoiBytes())
        OfflineMapValidator.validatePoiFile(legacy)

        val sqlite = tempFolder.newFile("v5.poi")
        sqlite.writeBytes(OfflineMapTestFixtures.buildSqlitePoiBytes())
        OfflineMapValidator.validatePoiFile(sqlite) { validPoiTables }

        val wrongTables = runCatching {
            OfflineMapValidator.validatePoiFile(sqlite) { setOf("unrelated_table") }
        }.exceptionOrNull()
        assertTrue(wrongTables is IOException)

        val garbage = tempFolder.newFile("garbage.poi")
        garbage.writeBytes(ByteArray(128) { 0x42 })
        assertTrue(runCatching { OfflineMapValidator.validatePoiFile(garbage) }.isFailure)
    }

    @Test
    fun validateRd5File_acceptsOldAndNewCrcAndRejectsCorruption() {
        val oldFmt = tempFolder.newFile("old.rd5")
        oldFmt.writeBytes(OfflineMapTestFixtures.buildValidRd5Bytes(useNewCrc = false))
        OfflineMapValidator.validateRd5File(oldFmt)

        val newFmt = tempFolder.newFile("new.rd5")
        newFmt.writeBytes(OfflineMapTestFixtures.buildValidRd5Bytes(useNewCrc = true))
        OfflineMapValidator.validateRd5File(newFmt)

        val truncated = tempFolder.newFile("short.rd5")
        truncated.writeBytes(ByteArray(100))
        assertTrue(runCatching { OfflineMapValidator.validateRd5File(truncated) }.isFailure)

        val badOffsets = tempFolder.newFile("bad_offsets.rd5")
        badOffsets.writeBytes(ByteArray(256) { 0 })
        assertTrue(runCatching { OfflineMapValidator.validateRd5File(badOffsets) }.isFailure)

        val truncatedTrailer = tempFolder.newFile("short_trailer.rd5")
        val validBytes = OfflineMapTestFixtures.buildValidRd5Bytes(useNewCrc = true)
        truncatedTrailer.writeBytes(validBytes.copyOf(validBytes.size - 10))
        assertTrue(runCatching { OfflineMapValidator.validateRd5File(truncatedTrailer) }.isFailure)

        val corruptedCrc = tempFolder.newFile("bad_crc.rd5")
        val bytes = validBytes.copyOf()
        bytes[bytes.size - 104] = (bytes[bytes.size - 104].toInt() xor 0xFF).toByte()
        corruptedCrc.writeBytes(bytes)
        assertTrue(runCatching { OfflineMapValidator.validateRd5File(corruptedCrc) }.isFailure)

        val stdCrcInvertedWrong = tempFolder.newFile("std_crc_wrong.rd5")
        val stdWrongBytes = validBytes.copyOf()
        val stdCrc = CRC32().apply { update(stdWrongBytes, 0, 200) }.value.toInt()
        ByteBuffer.wrap(stdWrongBytes, stdWrongBytes.size - 104, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(stdCrc)
        stdCrcInvertedWrong.writeBytes(stdWrongBytes)
        assertTrue(runCatching { OfflineMapValidator.validateRd5File(stdCrcInvertedWrong) }.isFailure)
    }

    @Test
    fun extractAndValidateZoneZip_extractsValidBundleVerifiesRd5CountAndBlocksZipSlip() {
        val validZip = tempFolder.newFile("southern-zone.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = validZip,
            pmtilesFileName = "southern-zone.pmtiles",
            poiFileName = "southern-zone.poi",
            segmentNames = listOf("E75_N10.rd5", "E75_N15.rd5"),
        )

        val staging = File(tempFolder.root, "staging-valid")
        val rd5Count = OfflineMapValidator.extractAndValidateZoneZip(
            zipFile = validZip,
            pmtilesFileName = "southern-zone.pmtiles",
            poiFileName = "southern-zone.poi",
            expectedRd5Count = 2,
            stagingDir = staging,
            sqliteTableInspector = { validPoiTables },
        )
        assertEquals(2, rd5Count)
        assertTrue(File(staging, "southern-zone.pmtiles").isFile)
        assertTrue(File(staging, "southern-zone.poi").isFile)
        assertTrue(File(staging, "segments/E75_N10.rd5").isFile)
        assertTrue(File(staging, "segments/E75_N15.rd5").isFile)

        // Mismatched rd5Count must fail with IOException
        val mismatchError = runCatching {
            OfflineMapValidator.extractAndValidateZoneZip(
                zipFile = validZip,
                pmtilesFileName = "southern-zone.pmtiles",
                poiFileName = "southern-zone.poi",
                expectedRd5Count = 15,
                stagingDir = File(tempFolder.root, "staging-count-mismatch"),
                sqliteTableInspector = { validPoiTables },
            )
        }.exceptionOrNull()
        assertTrue(mismatchError is IOException)

        // Zip-Slip path traversal must throw SecurityException
        val zipSlip = tempFolder.newFile("slip.zip")
        OfflineMapTestFixtures.writeCustomZip(
            zipSlip,
            mapOf("../evil.pmtiles" to OfflineMapTestFixtures.buildValidMapBytes()),
        )
        val slipError = runCatching {
            OfflineMapValidator.extractAndValidateZoneZip(
                zipFile = zipSlip,
                pmtilesFileName = "southern-zone.pmtiles",
                poiFileName = "southern-zone.poi",
                expectedRd5Count = 1,
                stagingDir = File(tempFolder.root, "staging-slip"),
                sqliteTableInspector = { validPoiTables },
            )
        }.exceptionOrNull()
        assertTrue(slipError is SecurityException)

        // Unexpected zone entry must throw SecurityException
        val wrongZoneZip = tempFolder.newFile("wrong.zip")
        OfflineMapTestFixtures.writeZoneZip(
            dest = wrongZoneZip,
            pmtilesFileName = "northern-zone.pmtiles",
            poiFileName = "northern-zone.poi",
            segmentNames = listOf("E75_N25.rd5"),
        )
        val wrongZoneError = runCatching {
            OfflineMapValidator.extractAndValidateZoneZip(
                zipFile = wrongZoneZip,
                pmtilesFileName = "southern-zone.pmtiles",
                poiFileName = "southern-zone.poi",
                expectedRd5Count = 1,
                stagingDir = File(tempFolder.root, "staging-wrong"),
                sqliteTableInspector = { validPoiTables },
            )
        }.exceptionOrNull()
        assertTrue(wrongZoneError is SecurityException)
    }
}

internal object OfflineMapTestFixtures {
    data class CatalogZoneSpec(
        val id: String,
        val name: String,
        val coverage: String,
        val fileName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val sha256: String,
        val pmtilesFile: String,
        val poiFile: String,
        val rd5Count: Int,
        val bbox: GeoBoundingBox? = null,
    )

    data class CatalogCountrySpec(
        val id: String,
        val name: String,
        val version: String,
        val generatedAtUtc: String = "2026-12-01T04:15:00Z",
        val zones: List<CatalogZoneSpec>,
    )

    fun catalogJson(
        schemaVersion: Int = 1,
        updatedAtUtc: String = "2026-12-05T10:00:00Z",
        countries: List<CatalogCountrySpec>,
    ): String = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("updatedAtUtc", updatedAtUtc)
        put(
            "countries",
            JSONArray().apply {
                for (country in countries) {
                    put(
                        JSONObject().apply {
                            put("id", country.id)
                            put("name", country.name)
                            put("version", country.version)
                            put("generatedAtUtc", country.generatedAtUtc)
                            put(
                                "zones",
                                JSONArray().apply {
                                    for (zone in country.zones) {
                                        put(
                                            JSONObject().apply {
                                                put("id", zone.id)
                                                put("name", zone.name)
                                                put("coverage", zone.coverage)
                                                put("fileName", zone.fileName)
                                                put("downloadUrl", zone.downloadUrl)
                                                put("sizeBytes", zone.sizeBytes)
                                                put("sha256", zone.sha256)
                                                put("pmtilesFile", zone.pmtilesFile)
                                                put("poiFile", zone.poiFile)
                                                put("rd5Count", zone.rd5Count)
                                                if (zone.bbox != null) {
                                                    put(
                                                        "bbox",
                                                        JSONArray().apply {
                                                            put(zone.bbox.minLon)
                                                            put(zone.bbox.minLat)
                                                            put(zone.bbox.maxLon)
                                                            put(zone.bbox.maxLat)
                                                        },
                                                    )
                                                } else {
                                                    put("bbox", JSONObject.NULL)
                                                }
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                }
            },
        )
    }.toString()

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun buildValidMapBytes(
        tileJson: String = """{"vector_layers":[{"id":"transportation"},{"id":"transportation_name"},{"id":"place"},{"id":"water"}]}""",
    ): ByteArray {
        val metadata = tileJson.toByteArray()
        val layer = byteArrayOf(0x78, 2, 0x0a, 5) + "water".toByteArray() + byteArrayOf(0x28, 0x80.toByte(), 0x20)
        val tile = byteArrayOf(0x1a, layer.size.toByte()) + layer
        return ByteBuffer.allocate(132 + metadata.size + tile.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("PMTiles".toByteArray(Charsets.US_ASCII))
            put(3)
            putLong(127).putLong(5)
            putLong(132).putLong(metadata.size.toLong())
            putLong(0).putLong(0)
            putLong(132L + metadata.size).putLong(tile.size.toLong())
            put(97, 1).put(98, 1).put(99, 1)
            put(100, 0).put(101, 14)
            position(127)
            put(byteArrayOf(1, 0, 1, tile.size.toByte(), 1))
            put(metadata)
            put(tile)
        }.array()
    }

    fun buildLegacyPoiBytes(extraPayloadSize: Int = 64): ByteArray =
        "mapsforge binary POI".toByteArray(Charsets.US_ASCII) + ByteArray(extraPayloadSize) { 0x22 }

    fun buildSqlitePoiBytes(extraPayloadSize: Int = 512): ByteArray =
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(extraPayloadSize) { 0x33 }

    fun buildValidRd5Bytes(useNewCrc: Boolean = true): ByteArray {
        val headerSize = 200
        val dataBytes = 40
        val lastOffset = (headerSize + dataBytes).toLong()
        val trailerSize = 112

        val headerBuf = ByteBuffer.allocate(headerSize).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until 25) {
            val offset = if (i < 24) (headerSize + i).toLong() else lastOffset
            headerBuf.putLong((0x1234L shl 48) or offset)
        }
        val headerBytes = headerBuf.array()
        val crc = CRC32().apply { update(headerBytes) }.value.toInt().inv()
        val crcData = if (useNewCrc) (crc xor 2) else crc

        val trailerBuf = ByteBuffer.allocate(trailerSize).order(ByteOrder.BIG_ENDIAN)
        trailerBuf.putLong(1_700_000_000_000L)
        trailerBuf.putInt(crcData)

        return ByteArrayOutputStream(headerSize + dataBytes + trailerSize).apply {
            write(headerBytes)
            write(ByteArray(dataBytes) { 0x55 })
            write(trailerBuf.array())
        }.toByteArray()
    }

    fun writeZoneZip(
        dest: File,
        pmtilesFileName: String,
        poiFileName: String,
        segmentNames: List<String> = listOf("E75_N10.rd5"),
        mapBytes: ByteArray = buildValidMapBytes(),
        poiBytes: ByteArray = buildSqlitePoiBytes(),
        rd5Bytes: ByteArray = buildValidRd5Bytes(),
    ) {
        val entries = LinkedHashMap<String, ByteArray>().apply {
            put(pmtilesFileName, mapBytes)
            put(poiFileName, poiBytes)
            put("NOTICE.txt", "Map data (c) OpenStreetMap contributors".toByteArray(Charsets.UTF_8))
            for (seg in segmentNames) {
                put("segments/$seg", rd5Bytes)
            }
        }
        writeCustomZip(dest, entries)
    }

    fun writeCustomZip(dest: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }
}
