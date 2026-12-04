package io.github.saltmango.navbeam.nav.routing

import java.net.URLDecoder

/** Coordinate-first destination representation for route planning. */
data class SharedLocation(
    val name: String,
    val lat: Double,
    val lng: Double,
)

/** Parses incoming shared URLs, text shares, or `geo:` URIs into a [SharedLocation] pin. */
object SharedLocationParser {
    private const val MAX_LABEL_CHARS = 120
    private val httpUrlRegex = Regex("https?://\\S+")
    private val geoLabelRegex = Regex("geo:[^?\\s]+\\?[^\\s]*\\(([^)]+)\\)")
    private val mapsPlaceRegex = Regex("/maps/place/([^/@?#]+)")
    private val queryLabelRegex = Regex("[?&](?:q|query)=([^&#]+)")
    private val bareCoordsRegex = Regex("^-?\\d+(?:\\.\\d+)?\\s*,\\s*-?\\d+(?:\\.\\d+)?$")
    private val genericLabels = setOf(
        "dropped pin",
        "shared location",
        "shared pin",
        "google maps",
    )

    fun parseSharedText(text: String): SharedLocation? {
        val coords = LocationParser.extractCoords(text) ?: return null
        val label = extractLabel(text) ?: "Shared location"
        return SharedLocation(
            name = label,
            lat = coords.first,
            lng = coords.second,
        )
    }

    fun extractShareUrl(text: String): String? {
        val bounded = if (text.length > LocationParser.MAX_INPUT_CHARS) {
            text.take(LocationParser.MAX_INPUT_CHARS)
        } else {
            text
        }
        return httpUrlRegex.find(bounded)?.value
            ?.trimEnd('.', ',', ';', ')', ']', '"', '\'')
    }

    /**
     * Extracts a human-readable destination label from shared Google Maps text, intent subject,
     * `geo:` label parameter, or resolved Maps URL path. Returns null when only generic labels
     * or raw coordinates are present so the caller can reverse-geocode instead.
     */
    fun extractLabel(
        text: String,
        resolvedUrl: String? = null,
        subject: String? = null,
    ): String? {
        val bounded = if (text.length > LocationParser.MAX_INPUT_CHARS) {
            text.take(LocationParser.MAX_INPUT_CHARS)
        } else {
            text
        }

        // 1. Check `geo:lat,lng?q=lat,lng(Place+Name)`
        geoLabelRegex.find(bounded)?.groupValues?.getOrNull(1)?.let { raw ->
            decodeCleanLabel(raw)?.let { return it }
        }

        // 2. Check non-URL lines in shared text (Google Maps places title on line above the URL)
        for (line in bounded.lineSequence()) {
            val cleaned = line
                .replace(httpUrlRegex, "")
                .replace(Regex("geo:\\S+"), "")
                .trim()
                .trim('-', '|', ':')
                .trim()
            val candidate = sanitizeLabel(cleaned)
            if (candidate != null) return candidate
        }

        // 3. Check Intent.EXTRA_SUBJECT
        if (!subject.isNullOrBlank()) {
            sanitizeLabel(subject)?.let { return it }
        }

        // 4. Check resolved URL `/maps/place/<Name>` or `?q=<Name>`
        if (!resolvedUrl.isNullOrBlank()) {
            mapsPlaceRegex.find(resolvedUrl)?.groupValues?.getOrNull(1)?.let { seg ->
                decodeCleanLabel(seg)?.let { return it }
            }
            queryLabelRegex.find(resolvedUrl)?.groupValues?.getOrNull(1)?.let { q ->
                decodeCleanLabel(q)?.let { return it }
            }
        }

        return null
    }

    private fun decodeCleanLabel(encoded: String): String? {
        val decoded = runCatching {
            URLDecoder.decode(encoded, Charsets.UTF_8.name())
        }.getOrDefault(encoded.replace('+', ' '))
        return sanitizeLabel(decoded)
    }

    private fun sanitizeLabel(raw: String): String? {
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower in genericLabels) return null
        if (lower.startsWith("see this location") || lower.startsWith("shared from")) return null
        if (bareCoordsRegex.matches(trimmed)) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return if (trimmed.length > MAX_LABEL_CHARS) trimmed.take(MAX_LABEL_CHARS).trim() else trimmed
    }
}
