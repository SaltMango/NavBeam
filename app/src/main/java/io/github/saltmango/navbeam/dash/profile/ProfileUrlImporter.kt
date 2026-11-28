package io.github.saltmango.navbeam.dash.profile

import io.github.saltmango.navbeam.core.AppDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Orchestrates bounded redirect-following profile downloads over HTTPS using [UrlSafetyPolicy]
 * and [HttpUrlFetcher], then parses the bounded payload via [DashProfileJsonCodec].
 */
class ProfileUrlImporter(
    private val dnsResolver: DnsResolver = SystemDnsResolver,
    private val httpFetcher: HttpUrlFetcher = DefaultHttpUrlFetcher,
    private val ioDispatcher: CoroutineDispatcher = AppDispatchers.networking,
) {
    companion object {
        const val MAX_URL_LENGTH = UrlSafetyPolicy.MAX_URL_LENGTH
        const val MAX_REDIRECTS = 2
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 8_000

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val defaultInstance = ProfileUrlImporter()

        suspend fun importFromUrl(rawUrl: String): Result<ImportedProfilePayload> =
            defaultInstance.importFromUrl(rawUrl)

        fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
            UrlSafetyPolicy.validateAndNormalizeUrl(rawUrl)
    }

    fun validateAndNormalizeUrl(rawUrl: String): Result<URL> =
        UrlSafetyPolicy.validateAndNormalizeUrl(rawUrl)

    fun validateHostAddress(host: String): InetAddress =
        UrlSafetyPolicy.validateHostAddress(host, dnsResolver)

    suspend fun importFromUrl(rawUrl: String): Result<ImportedProfilePayload> = withContext(ioDispatcher) {
        runCatching {
            var currentUrl = validateAndNormalizeUrl(rawUrl).getOrThrow()
            var redirects = 0

            while (true) {
                val pinnedAddress = validateHostAddress(currentUrl.host)

                val nextUrl: URL? = try {
                    httpFetcher.fetch(
                        url = currentUrl,
                        pinnedAddress = pinnedAddress,
                        connectTimeoutMs = CONNECT_TIMEOUT_MS,
                        readTimeoutMs = READ_TIMEOUT_MS,
                    ).use { response ->
                        val status = response.statusCode
                        if (status in REDIRECT_CODES) {
                            if (redirects >= MAX_REDIRECTS) {
                                throw SecurityException("Too many redirects (maximum $MAX_REDIRECTS allowed).")
                            }
                            val location = response.locationHeader?.trim().orEmpty()
                            if (location.isEmpty()) {
                                throw IllegalStateException("Redirect response missing Location header.")
                            }
                            val resolvedLocation = try {
                                currentUrl.toURI().resolve(location).toString()
                            } catch (_: Exception) {
                                throw IllegalArgumentException("Invalid redirect target URL.")
                            }
                            validateAndNormalizeUrl(resolvedLocation).getOrThrow()
                        } else {
                            if (status !in 200..299) {
                                throw IllegalStateException("Download failed (HTTP $status).")
                            }
                            if (response.contentLength > DashProfileJsonCodec.MAX_PROFILE_BYTES) {
                                throw SecurityException(
                                    "Remote profile is too large (${response.contentLength} bytes). Maximum allowed size is 64 KB."
                                )
                            }
                            val stream = response.bodyStream
                                ?: throw IllegalStateException("Server returned an empty response.")

                            val boundedBytes = readBoundedBytes(stream)
                            val profile = DashProfileJsonCodec.fromStream(ByteArrayInputStream(boundedBytes)).getOrThrow()
                            return@withContext Result.success(
                                ImportedProfilePayload(
                                    profile = profile,
                                    sourceLabel = buildSourceLabel(currentUrl),
                                )
                            )
                        }
                    }
                } catch (e: SecurityException) {
                    throw e
                } catch (e: IllegalArgumentException) {
                    throw e
                } catch (e: IllegalStateException) {
                    throw e
                } catch (_: SocketTimeoutException) {
                    throw IOException("Connection timed out while fetching profile.")
                } catch (_: UnknownHostException) {
                    throw IOException("Unable to reach host. Check the URL and your connection.")
                } catch (_: SSLException) {
                    throw SecurityException("Secure HTTPS connection failed.")
                } catch (e: IOException) {
                    if (e.message?.startsWith("Unable to resolve host") == true) throw e
                    throw IOException("Unable to download profile. Check the URL and your connection.")
                }

                if (nextUrl != null) {
                    currentUrl = nextUrl
                    redirects++
                }
            }

            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    }

    private fun readBoundedBytes(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > DashProfileJsonCodec.MAX_PROFILE_BYTES) {
                throw SecurityException("Remote profile exceeds maximum size limit of 64 KB.")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun buildSourceLabel(url: URL): String {
        val path = url.path.orEmpty().ifBlank { "/" }
        return "${url.host}$path"
    }
}
