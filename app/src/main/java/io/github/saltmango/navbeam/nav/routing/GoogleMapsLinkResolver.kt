package io.github.saltmango.navbeam.nav.routing

import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

fun interface SharedLinkResolver {
    /**
     * Expands a shortened map share URL into a URL or text containing destination coordinates,
     * returning `null` if resolution fails or the host is not allowlisted.
     */
    suspend fun resolve(url: String): String?
}

/**
 * Resolves shortened Google Maps share links (`maps.app.goo.gl`, `goo.gl/maps`, `g.co/maps`)
 * by following allowlisted redirects off the main thread.
 */
class HttpGoogleMapsLinkResolver(
    private val dispatcher: CoroutineDispatcher = AppDispatchers.io,
) : SharedLinkResolver {

    override suspend fun resolve(url: String): String? = withContext(dispatcher) {
        val initialUri = runCatching { URI(url.trim()) }.getOrNull() ?: return@withContext null
        if (!isExpandableShortUri(initialUri)) return@withContext null

        var currentUrl = if (initialUri.scheme.equals("http", ignoreCase = true)) {
            "https://${initialUri.rawAuthority}${initialUri.rawPath.orEmpty()}" +
                (initialUri.rawQuery?.let { "?$it" }.orEmpty())
        } else {
            initialUri.toString()
        }

        for (hop in 0 until MAX_REDIRECT_HOPS) {
            var conn: HttpURLConnection? = null
            try {
                val parsed = URL(currentUrl)
                val host = parsed.host?.lowercase().orEmpty()
                if (!isAllowedHost(host)) return@withContext null

                conn = (parsed.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                }

                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) return@withContext currentUrl
                    val nextUrl = runCatching { URL(parsed, location).toString() }.getOrNull()
                        ?: return@withContext currentUrl

                    // Return immediately as soon as any redirect Location already carries coords.
                    if (LocationParser.extractCoords(nextUrl) != null) {
                        return@withContext nextUrl
                    }

                    val nextHost = runCatching { URL(nextUrl).host?.lowercase().orEmpty() }.getOrDefault("")
                    if (!isAllowedHost(nextHost)) {
                        return@withContext currentUrl
                    }
                    currentUrl = nextUrl
                    continue
                }

                if (code in 200..299) {
                    if (LocationParser.extractCoords(currentUrl) != null) {
                        return@withContext currentUrl
                    }
                    val html = conn.inputStream.use {
                        RouterSupport.readBoundedUtf8(it, maxBytes = MAX_HTML_BYTES)
                    }
                    val embeddedCoords = LocationParser.extractCoords(html)
                    if (embeddedCoords != null) {
                        return@withContext "$currentUrl\n!3d${embeddedCoords.first}!4d${embeddedCoords.second}"
                    }
                    val embeddedUrl = canonicalMapsUrlRegex.find(html)?.value
                    if (embeddedUrl != null) {
                        val urlCoords = LocationParser.extractCoords(embeddedUrl)
                        if (urlCoords != null) {
                            return@withContext "$embeddedUrl\n!3d${urlCoords.first}!4d${urlCoords.second}"
                        }
                        return@withContext embeddedUrl
                    }
                    return@withContext currentUrl
                }

                return@withContext null
            } catch (e: Exception) {
                AppLog.w(TAG, "Failed expanding shared Maps link: ${e.javaClass.simpleName}")
                return@withContext null
            } finally {
                conn?.disconnect()
            }
        }
        currentUrl
    }

    companion object {
        private const val TAG = "GoogleMapsLinkResolver"
        private const val MAX_REDIRECT_HOPS = 6
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val READ_TIMEOUT_MS = 6_000
        private const val MAX_HTML_BYTES = 65_536

        private val canonicalMapsUrlRegex =
            Regex("""https://(?:www\.)?google\.com/maps[^\s"'<>]+""")

        private val fixedAllowedHosts = setOf(
            "maps.app.goo.gl",
            "goo.gl",
            "g.co",
            "maps.google.com",
            "www.google.com",
            "google.com",
            "consent.google.com",
        )

        fun isExpandableMapsShortUrl(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
            return isExpandableShortUri(uri)
        }

        private fun isExpandableShortUri(uri: URI): Boolean {
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.rawPath.orEmpty()
            return when (host) {
                "maps.app.goo.gl" -> true
                "goo.gl" -> path.startsWith("/maps")
                "g.co" -> path.startsWith("/maps") || path.startsWith("/kgs")
                else -> false
            }
        }

        private val googleMapsSubdomainRegex =
            Regex("""^(?:maps|www)\.google\.(?:com|co\.[a-z]{2}|com\.[a-z]{2}|[a-z]{2,3})$""")

        internal fun isAllowedHost(host: String): Boolean {
            val h = host.lowercase()
            if (h in fixedAllowedHosts) return true
            return googleMapsSubdomainRegex.matches(h)
        }
    }
}
