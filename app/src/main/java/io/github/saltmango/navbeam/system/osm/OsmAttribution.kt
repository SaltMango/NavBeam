package io.github.saltmango.navbeam.system.osm

/**
 * Required OpenStreetMap ODbL 1.0 and open-source map/routing library attributions.
 */
object OsmAttribution {
    const val SHORT = "© OpenStreetMap contributors (ODbL)"
    const val DASH_BADGE = "© OpenStreetMap"
    const val FULL =
        "Map data © OpenStreetMap contributors under ODbL 1.0 · Vector maps via Mapsforge (LGPL-3.0) · Routing via BRouter (MIT)"

    const val MENU_SUMMARY = "© OpenStreetMap contributors (ODbL 1.0) · Mapsforge · BRouter"
    const val DOWNLOAD_DESCRIPTION =
        "Downloads Mapsforge vector maps, offline POI search, and BRouter routing grids. Routing works within downloaded zones."

    const val COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
    const val ODBL_URL = "https://opendatacommons.org/licenses/odbl/1-0/"
    const val MAPSFORGE_LICENSE_URL = "https://github.com/mapsforge/mapsforge/blob/master/COPYING.LESSER"
    const val BROUTER_LICENSE_URL = "https://github.com/abrensch/brouter/blob/master/LICENSE"

    val detailLinks = listOf(
        "OpenStreetMap Copyright" to COPYRIGHT_URL,
        "Open Database License (ODbL 1.0)" to ODBL_URL,
        "Mapsforge License (LGPL-3.0)" to MAPSFORGE_LICENSE_URL,
        "BRouter License (MIT)" to BROUTER_LICENSE_URL,
    )

    val compactLinks = listOf(
        "OSM Copyright" to COPYRIGHT_URL,
        "ODbL 1.0" to ODBL_URL,
        "Mapsforge" to MAPSFORGE_LICENSE_URL,
        "BRouter" to BROUTER_LICENSE_URL,
    )
}
