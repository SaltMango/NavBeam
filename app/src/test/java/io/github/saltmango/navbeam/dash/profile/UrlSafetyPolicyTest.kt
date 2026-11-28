package io.github.saltmango.navbeam.dash.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URL

class UrlSafetyPolicyTest {

    @Test
    fun validateSupportedExtension_acceptsOnlyJsonAndNavbeam() {
        assertTrue(runCatching { UrlSafetyPolicy.validateSupportedExtension("profile.json") }.isSuccess)
        assertTrue(runCatching { UrlSafetyPolicy.validateSupportedExtension("PROFILE.NAVBEAM") }.isSuccess)
        assertTrue(runCatching { UrlSafetyPolicy.validateSupportedExtension("notes.txt") }.isFailure)
        assertTrue(runCatching { UrlSafetyPolicy.validateSupportedExtension("file.apk") }.isFailure)
        assertTrue(runCatching { UrlSafetyPolicy.validateSupportedExtension(null) }.isFailure)
    }

    @Test
    fun validateAndNormalizeUrl_rewritesGitHubBlobAndRejectsBadInputs() {
        val normalized = UrlSafetyPolicy.validateAndNormalizeUrl(
            "  https://github.com/SaltMango/NavBeam/blob/main/DashProfile.json?raw=1#L2  "
        ).getOrThrow()
        assertEquals(
            URL("https://raw.githubusercontent.com/SaltMango/NavBeam/main/DashProfile.json"),
            normalized,
        )

        assertTrue(UrlSafetyPolicy.validateAndNormalizeUrl("http://example.com/a.json").isFailure)
        assertTrue(UrlSafetyPolicy.validateAndNormalizeUrl("https://user@example.com/a.json").isFailure)
        assertTrue(UrlSafetyPolicy.validateAndNormalizeUrl("https://example.com:8443/a.json").isFailure)
        assertTrue(UrlSafetyPolicy.validateAndNormalizeUrl("https://example.com/../a.json").isFailure)
    }

    @Test
    fun validateHostAddress_rejectsPrivateAndAcceptsPublicDns() {
        val publicIp = InetAddress.getByAddress("example.com", byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))
        val ok = runCatching { UrlSafetyPolicy.validateHostAddress("example.com") { arrayOf(publicIp) } }
        assertTrue(ok.isSuccess)
        assertEquals(publicIp, ok.getOrThrow())

        val privateIp = InetAddress.getByAddress("evil.example", byteArrayOf(10, 0, 0, 1))
        val bad = runCatching { UrlSafetyPolicy.validateHostAddress("evil.example") { arrayOf(publicIp, privateIp) } }
        assertTrue(bad.isFailure)
        assertTrue(bad.exceptionOrNull() is SecurityException)

        assertFalse(UrlSafetyPolicy.isDisallowedAddress(publicIp))
        assertTrue(UrlSafetyPolicy.isDisallowedAddress(privateIp))
        assertTrue(runCatching { UrlSafetyPolicy.validateHostAddress("localhost") { emptyArray() } }.isFailure)
    }
}
