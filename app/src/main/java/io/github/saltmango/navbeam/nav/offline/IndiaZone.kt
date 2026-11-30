package io.github.saltmango.navbeam.nav.offline

/**
 * Six regional India offline map zones matching Mapsforge & Geofabrik India extracts.
 *
 * Each zone bundles a Mapsforge vector map (`.map`), offline POI search index (`.poi`),
 * and the 5°×5° BRouter routing segments (`.rd5`) covering that zone.
 */
enum class IndiaZone(
    val id: String,
    val displayName: String,
    val statesSummary: String,
    val rd5Segments: List<String>,
) {
    SOUTHERN(
        id = "southern-zone",
        displayName = "Southern Zone",
        statesSummary = "Kerala, Tamil Nadu, Karnataka, Andhra Pradesh, Telangana, Puducherry, Lakshadweep, Andaman & Nicobar",
        rd5Segments = listOf(
            "E70_N5.rd5", "E70_N10.rd5", "E70_N15.rd5",
            "E75_N5.rd5", "E75_N10.rd5", "E75_N15.rd5",
            "E80_N5.rd5", "E80_N10.rd5", "E80_N15.rd5",
            "E85_N15.rd5",
            "E90_N5.rd5", "E90_N10.rd5", "E90_N15.rd5",
            "E95_N5.rd5", "E95_N10.rd5",
        ),
    ),
    WESTERN(
        id = "western-zone",
        displayName = "Western Zone",
        statesSummary = "Maharashtra, Gujarat, Goa, Dadra & Nagar Haveli, Daman & Diu",
        rd5Segments = listOf(
            "E65_N20.rd5",
            "E70_N10.rd5", "E70_N15.rd5", "E70_N20.rd5",
            "E75_N10.rd5", "E75_N15.rd5", "E75_N20.rd5",
            "E80_N15.rd5", "E80_N20.rd5",
        ),
    ),
    CENTRAL(
        id = "central-zone",
        displayName = "Central Zone",
        statesSummary = "Madhya Pradesh, Chhattisgarh, Uttar Pradesh, Uttarakhand",
        rd5Segments = listOf(
            "E70_N20.rd5", "E70_N25.rd5",
            "E75_N15.rd5", "E75_N20.rd5", "E75_N25.rd5", "E75_N30.rd5",
            "E80_N15.rd5", "E80_N20.rd5", "E80_N25.rd5", "E80_N30.rd5",
        ),
    ),
    NORTHERN(
        id = "northern-zone",
        displayName = "Northern Zone",
        statesSummary = "Delhi, Rajasthan, Haryana, Punjab, Chandigarh, Himachal Pradesh, Jammu & Kashmir, Ladakh",
        rd5Segments = listOf(
            "E65_N20.rd5", "E65_N25.rd5",
            "E70_N20.rd5", "E70_N25.rd5", "E70_N30.rd5", "E70_N35.rd5",
            "E75_N20.rd5", "E75_N25.rd5", "E75_N30.rd5", "E75_N35.rd5",
        ),
    ),
    EASTERN(
        id = "eastern-zone",
        displayName = "Eastern Zone",
        statesSummary = "West Bengal, Odisha, Bihar, Jharkhand",
        rd5Segments = listOf(
            "E80_N15.rd5", "E80_N20.rd5", "E80_N25.rd5",
            "E85_N15.rd5", "E85_N20.rd5", "E85_N25.rd5",
        ),
    ),
    NORTH_EASTERN(
        id = "north-eastern-zone",
        displayName = "North-Eastern Zone",
        statesSummary = "Assam, Sikkim, Arunachal Pradesh, Meghalaya, Manipur, Mizoram, Nagaland, Tripura",
        rd5Segments = listOf(
            "E85_N20.rd5", "E85_N25.rd5",
            "E90_N20.rd5", "E90_N25.rd5",
            "E95_N20.rd5", "E95_N25.rd5",
        ),
    );

    val mapFileName: String get() = "$id.map"
    val poiFileName: String get() = "$id.poi"

    val mapDownloadUrls: List<String>
        get() = listOf(
            "https://ftp-stud.hs-esslingen.de/pub/Mirrors/download.mapsforge.org/maps/v5/asia/india/$mapFileName",
            "https://download.mapsforge.org/maps/v5/asia/india/$mapFileName",
        )

    val poiDownloadUrls: List<String>
        get() = listOf(
            "https://ftp-stud.hs-esslingen.de/pub/Mirrors/download.mapsforge.org/pois/v5/asia/india/$poiFileName",
            "https://download.mapsforge.org/pois/v5/asia/india/$poiFileName",
        )

    fun rd5DownloadUrl(segmentFileName: String): String =
        "https://brouter.de/brouter/segments4/$segmentFileName"

    companion object {
        fun fromId(id: String?): IndiaZone? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
    }
}
