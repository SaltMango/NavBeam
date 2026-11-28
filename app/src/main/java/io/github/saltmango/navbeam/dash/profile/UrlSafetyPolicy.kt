package io.github.saltmango.navbeam.dash.profile

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.UnknownHostException

fun interface DnsResolver {
    fun resolveAll(host: String): Array<InetAddress>
}

object SystemDnsResolver : DnsResolver {
    override fun resolveAll(host: String): Array<InetAddress> = InetAddress.getAllByName(host)
}

/**
 * Pure-Kotlin URL normalization and SSRF IP/CIDR policy for remote profile imports.
 */
object UrlSafetyPolicy {
    const val MAX_URL_LENGTH = 2048
    private val ALLOWED_EXTENSIONS = setOf("json", "navbeam")
    private val GITHUB_SEGMENT_REGEX = Regex("^[A-Za-z0-9._-]+$")

    fun validateSupportedExtension(fileName: String?) {
        val clean = fileName?.trim().orEmpty()
        if (clean.isEmpty()) {
            throw IllegalArgumentException(
                "Unsupported file type. Only .json and .navbeam profile files are allowed."
            )
        }
        val baseName = clean.substringAfterLast('/').substringAfterLast('\\')
        val lastDot = baseName.lastIndexOf('.')
        if (lastDot <= 0) {
            throw IllegalArgumentException(
                "Unsupported file type. Only .json and .navbeam profile files are allowed."
            )
        }
        val ext = baseName.substring(lastDot + 1).lowercase()
        if (ext !in ALLOWED_EXTENSIONS) {
            throw IllegalArgumentException(
                "Unsupported file '.$ext'. Only .json and .navbeam profile files are allowed."
            )
        }
    }

    fun validateAndNormalizeUrl(rawUrl: String): Result<URL> = runCatching {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Please enter a profile URL.")
        }
        if (trimmed.length > MAX_URL_LENGTH) {
            throw IllegalArgumentException("URL exceeds maximum length of $MAX_URL_LENGTH characters.")
        }
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F || it.isWhitespace() }) {
            throw IllegalArgumentException("URL contains invalid whitespace or control characters.")
        }
        if (trimmed.contains('\\')) {
            throw SecurityException("URL contains disallowed backslash characters.")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid URL format.")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "https") {
            throw SecurityException("Only HTTPS URLs are allowed.")
        }
        if (uri.isOpaque) {
            throw IllegalArgumentException("Invalid HTTPS URL.")
        }
        if (uri.userInfo != null || uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) {
            throw SecurityException("URLs with embedded credentials are not allowed.")
        }

        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("URL must include a valid hostname.")

        if (uri.port != -1 && uri.port != 443) {
            throw SecurityException("Only standard HTTPS port (443) is allowed.")
        }

        val rawPath = uri.rawPath.orEmpty()
        validatePathSegments(rawPath)

        val normalizedUri = if (host == "github.com" || host == "www.github.com") {
            convertGitHubBlobUriIfApplicable(rawPath, uri) ?: uri
        } else {
            uri
        }

        val targetRawPath = normalizedUri.rawPath.orEmpty()
        val lastRawSegment = targetRawPath.substringAfterLast('/')
        val targetFileName = if (lastRawSegment.isNotEmpty()) decodePathSegment(lastRawSegment) else ""
        validateSupportedExtension(targetFileName)

        URL(normalizedUri.toASCIIString())
    }

    fun validateHostAddress(host: String, dnsResolver: DnsResolver = SystemDnsResolver): InetAddress {
        val lookupHost = host.trim().removePrefix("[").removeSuffix("]").lowercase()
        if (lookupHost.isEmpty()) {
            throw IllegalArgumentException("URL must include a valid hostname.")
        }
        if (lookupHost == "localhost" ||
            lookupHost.endsWith(".localhost") ||
            lookupHost.endsWith(".local") ||
            lookupHost.endsWith(".internal")
        ) {
            throw SecurityException("Local and private network hosts are not allowed.")
        }

        val addresses = try {
            dnsResolver.resolveAll(lookupHost)
        } catch (_: UnknownHostException) {
            throw IOException("Unable to resolve host '$lookupHost'.")
        }

        if (addresses.isEmpty()) {
            throw SecurityException("Host '$lookupHost' did not resolve to a valid IP address.")
        }

        for (addr in addresses) {
            if (isDisallowedAddress(addr)) {
                throw SecurityException("Connections to private, loopback, link-local, or multicast addresses are not allowed.")
            }
        }
        return addresses.first()
    }

    fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        return isDisallowedIpBytes(addr.address)
    }

    internal fun isDisallowedIpBytes(bytes: ByteArray): Boolean {
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            return when {
                b0 == 0 -> true                           // 0.0.0.0/8 unspecified
                b0 == 10 -> true                          // 10.0.0.0/8 private
                b0 == 127 -> true                         // 127.0.0.0/8 loopback
                b0 == 169 && b1 == 254 -> true            // 169.254.0.0/16 link-local
                b0 == 172 && b1 in 16..31 -> true         // 172.16.0.0/12 private
                b0 == 192 && b1 == 0 && b2 == 0 -> true   // 192.0.0.0/24 IETF protocol assignments
                b0 == 192 && b1 == 0 && b2 == 2 -> true   // 192.0.2.0/24 TEST-NET-1
                b0 == 192 && b1 == 168 -> true            // 192.168.0.0/16 private
                b0 == 198 && b1 in 18..19 -> true         // 198.18.0.0/15 benchmarking
                b0 == 198 && b1 == 51 && b2 == 100 -> true // 198.51.100.0/24 TEST-NET-2
                b0 == 203 && b1 == 0 && b2 == 113 -> true // 203.0.113.0/24 TEST-NET-3
                b0 == 100 && (b1 and 0xC0) == 64 -> true  // 100.64.0.0/10 CGNAT
                b0 in 224..239 -> true                    // 224.0.0.0/4 multicast
                b0 >= 240 -> true                         // 240.0.0.0/4 reserved & broadcast
                else -> false
            }
        }
        if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            val first15Zero = (0 until 15).all { bytes[it].toInt() == 0 }
            if (first15Zero && (bytes[15].toInt() == 0 || bytes[15].toInt() == 1)) {
                return true // :: and ::1
            }
            val first10Zero = (0 until 10).all { bytes[it].toInt() == 0 }
            val isV4Mapped = first10Zero && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
            val isV4Compat = first10Zero && bytes[10].toInt() == 0 && bytes[11].toInt() == 0
            if (isV4Mapped || isV4Compat) {
                return isDisallowedIpBytes(bytes.copyOfRange(12, 16))
            }
            // NAT64: 64:ff9b::/96 and 64:ff9b:1::/48
            if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) {
                val bytes4To11Zero = (4 until 12).all { bytes[it].toInt() == 0 }
                val isLocalNat64 = (bytes[4].toInt() and 0xFF) == 0x00 && (bytes[5].toInt() and 0xFF) == 0x01
                if (bytes4To11Zero || isLocalNat64) return true
            }
            // Teredo: 2001:0000::/32
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true
            // 6to4: 2002::/16
            if (b0 == 0x20 && b1 == 0x02) return true
            // Documentation: 2001:0db8::/32
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true
            // Discard-only: 0100::/64
            if (b0 == 0x01 && b1 == 0x00 && (2 until 8).all { bytes[it].toInt() == 0 }) return true
            if ((b0 and 0xFE) == 0xFC) return true                // fc00::/7 ULA
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true  // fe80::/10 link-local
            if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true  // fec0::/10 site-local
            if (b0 == 0xFF) return true                           // ff00::/8 multicast
            return false
        }
        return true
    }

    private fun validatePathSegments(rawPath: String) {
        if (rawPath.isEmpty()) return
        val rawSegments = rawPath.split('/')
        for (rawSeg in rawSegments) {
            if (rawSeg == "." || rawSeg == "..") {
                throw SecurityException("URL path traversal segments are not allowed.")
            }
            val decoded = decodePathSegment(rawSeg)
            if (decoded == "." || decoded == ".." || decoded.contains('/') || decoded.contains('\\')) {
                throw SecurityException("URL path traversal segments are not allowed.")
            }
            if (decoded.any { it.code < 0x20 || it.code == 0x7F }) {
                throw SecurityException("URL path contains disallowed control characters.")
            }
        }
    }

    private fun convertGitHubBlobUriIfApplicable(rawPath: String, originalUri: URI): URI? {
        val segments = rawPath.trimStart('/').split('/')
        if (segments.size < 3 || segments[2] != "blob") {
            return null
        }
        // Must have <owner>/<repo>/blob/<ref>/<path...> with no empty segments
        if (segments.size < 5 || segments.any { it.isEmpty() }) {
            throw IllegalArgumentException(
                "Incomplete GitHub file URL. Expected https://github.com/<owner>/<repo>/blob/<ref>/<path>."
            )
        }
        val owner = decodePathSegment(segments[0])
        val repo = decodePathSegment(segments[1])
        if (!GITHUB_SEGMENT_REGEX.matches(owner) || owner == "." || owner == ".." ||
            !GITHUB_SEGMENT_REGEX.matches(repo) || repo == "." || repo == ".."
        ) {
            throw IllegalArgumentException("Invalid GitHub repository owner or name.")
        }

        val rawTargetPath = "/" + listOf(segments[0], segments[1]).plus(segments.drop(3)).joinToString("/")
        return URI(
            "https",
            null,
            "raw.githubusercontent.com",
            originalUri.port,
            rawTargetPath,
            null,
            null,
        )
    }

    private fun decodePathSegment(segment: String): String {
        if (!segment.contains('%')) return segment
        val bytes = ByteArrayOutputStream(segment.length)
        var i = 0
        while (i < segment.length) {
            val ch = segment[i]
            if (ch == '%') {
                if (i + 2 >= segment.length) {
                    throw IllegalArgumentException("Malformed percent-encoding in URL path.")
                }
                val hi = segment[i + 1].digitToIntOrNull(16)
                    ?: throw IllegalArgumentException("Malformed percent-encoding in URL path.")
                val lo = segment[i + 2].digitToIntOrNull(16)
                    ?: throw IllegalArgumentException("Malformed percent-encoding in URL path.")
                bytes.write((hi shl 4) or lo)
                i += 3
            } else {
                val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                bytes.write(utf8)
                i++
            }
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }
}
