package io.github.saltmango.navbeam.nav.routing

/**
 * Extracts bounded latitude/longitude coordinates from `geo:` URIs and Google Maps links.
 */
object LocationParser {
    const val MAX_INPUT_CHARS = 8192

    private val coord3d4d = Regex("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)")
    private val coordAt   = Regex("@(-?\\d+\\.\\d+)(?:,|%2[Cc])(-?\\d+\\.\\d+)")
    private val coordQ    = Regex("(?:[?&](?:q|query|destination|daddr)=|google\\.navigation:q=)(-?\\d+\\.\\d+)(?:,|%2[Cc])\\s*(-?\\d+\\.\\d+)")
    private val coordLl   = Regex("[?&](?:ll|center|sll)=(-?\\d+\\.\\d+)(?:,|%2[Cc])(-?\\d+\\.\\d+)")
    private val coordGeo  = Regex("geo:(-?\\d+\\.\\d+)(?:,|%2[Cc])(-?\\d+\\.\\d+)")

    fun extractCoords(text: String): Pair<Double, Double>? {
        val bounded = if (text.length > MAX_INPUT_CHARS) text.take(MAX_INPUT_CHARS) else text
        val normalized = normalizeUrlTokens(bounded)
        for (candidate in listOf(bounded, normalized)) {
            for (regex in listOf(coord3d4d, coordAt, coordQ, coordLl, coordGeo)) {
                val m = regex.find(candidate) ?: continue
                val lat = m.groupValues[1].toDoubleOrNull() ?: continue
                val lng = m.groupValues[2].toDoubleOrNull() ?: continue
                if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                    return lat to lng
                }
            }
        }
        return null
    }

    private fun normalizeUrlTokens(input: String): String = input
        .replace("%21", "!")
        .replace("%40", "@")
        .replace("%2C", ",", ignoreCase = true)
        .replace("%3D", "=", ignoreCase = true)
        .replace("%3F", "?", ignoreCase = true)
        .replace("%26", "&")
}
