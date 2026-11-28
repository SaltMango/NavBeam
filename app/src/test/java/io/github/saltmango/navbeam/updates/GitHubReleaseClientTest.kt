package io.github.saltmango.navbeam.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest

class GitHubReleaseClientTest {

    @Test
    fun isAllowedUpdateUrl_enforcesHttpsAndGitHubHostsOnly() {
        assertTrue(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk")))
        assertTrue(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://objects.githubusercontent.com/github-production-release-asset/123")))
        assertTrue(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://release-assets.githubusercontent.com/asset.apk")))
        assertTrue(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://github.com:443/SaltMango/NavBeam/releases/latest")))

        assertFalse(GitHubReleaseClient.isAllowedUpdateUrl(URL("http://github.com/SaltMango/NavBeam/app.apk")))
        assertFalse(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://evil.example.com/app.apk")))
        assertFalse(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://github.com.evil.com/app.apk")))
        assertFalse(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://user:pass@github.com/app.apk")))
        assertFalse(GitHubReleaseClient.isAllowedUpdateUrl(URL("https://github.com:8443/app.apk")))
    }

    @Test
    fun parseSha_preservesFullDigestAndVerifyChecksMatch() {
        val fullHex = "a".repeat(64)
        val parsedFull = GitHubReleaseClient.parseSha("Release checksum:\nsha256: $fullHex")
        assertEquals(fullHex, parsedFull)
        assertTrue(GitHubReleaseClient.verifySha256Digest(fullHex, parsedFull))
        assertFalse(GitHubReleaseClient.verifySha256Digest("b".repeat(64), parsedFull))

        val shortParsed = GitHubReleaseClient.parseSha("sha256: 1caad8bed911")
        assertEquals("1caad8bed911", shortParsed)
        assertTrue(GitHubReleaseClient.verifySha256Digest("1caad8bed911" + "0".repeat(52), shortParsed))
        assertFalse(GitHubReleaseClient.verifySha256Digest("2caad8bed911" + "0".repeat(52), shortParsed))
    }

    @Test
    fun downloadToFile_verifiesSha256AndRejectsTamperedPayload() {
        val payload = "synthetic-apk-bytes".toByteArray(Charsets.UTF_8)
        val expectedHash = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val tempDir = java.nio.file.Files.createTempDirectory("update-test").toFile()
        try {
            val dest = File(tempDir, "navbeam-update.apk")

            val ok = GitHubReleaseClient.downloadToFile(
                url = "https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk",
                destFile = dest,
                expectedSha256 = expectedHash,
                opener = { url ->
                    if (url.host == "github.com") {
                        GitHubReleaseClient.HttpStreamResult(
                            statusCode = 302,
                            contentLength = -1L,
                            locationHeader = "https://objects.githubusercontent.com/asset.apk",
                            bodyStream = null,
                        )
                    } else {
                        GitHubReleaseClient.HttpStreamResult(
                            statusCode = 200,
                            contentLength = payload.size.toLong(),
                            locationHeader = null,
                            bodyStream = ByteArrayInputStream(payload),
                        )
                    }
                },
                onProgress = {},
            )
            assertNotNull("Valid redirect and SHA-256 must succeed", ok)
            assertTrue(dest.exists())

            val badHash = GitHubReleaseClient.downloadToFile(
                url = "https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk",
                destFile = dest,
                expectedSha256 = "0".repeat(64),
                opener = {
                    GitHubReleaseClient.HttpStreamResult(
                        statusCode = 200,
                        contentLength = payload.size.toLong(),
                        locationHeader = null,
                        bodyStream = ByteArrayInputStream(payload),
                    )
                },
                onProgress = {},
            )
            assertNull("SHA-256 mismatch must fail and delete file", badHash)
            assertFalse(dest.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadToFile_blocksUntrustedAndExcessiveRedirects() {
        val tempDir = java.nio.file.Files.createTempDirectory("update-redirect-test").toFile()
        try {
            val dest = File(tempDir, "navbeam-update.apk")

            val evilRedirect = GitHubReleaseClient.downloadToFile(
                url = "https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk",
                destFile = dest,
                expectedSha256 = "",
                opener = {
                    GitHubReleaseClient.HttpStreamResult(
                        statusCode = 302,
                        contentLength = -1L,
                        locationHeader = "https://attacker.example/evil.apk",
                        bodyStream = null,
                    )
                },
                onProgress = {},
            )
            assertNull("Redirect to untrusted host must be rejected", evilRedirect)
            assertFalse(dest.exists())

            val httpDowngrade = GitHubReleaseClient.downloadToFile(
                url = "https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk",
                destFile = dest,
                expectedSha256 = "",
                opener = {
                    GitHubReleaseClient.HttpStreamResult(
                        statusCode = 302,
                        contentLength = -1L,
                        locationHeader = "http://objects.githubusercontent.com/asset.apk",
                        bodyStream = null,
                    )
                },
                onProgress = {},
            )
            assertNull("HTTP downgrade redirect must be rejected", httpDowngrade)

            val loopRedirect = GitHubReleaseClient.downloadToFile(
                url = "https://github.com/SaltMango/NavBeam/releases/download/v1.0/app.apk",
                destFile = dest,
                expectedSha256 = "",
                opener = {
                    GitHubReleaseClient.HttpStreamResult(
                        statusCode = 302,
                        contentLength = -1L,
                        locationHeader = "https://objects.githubusercontent.com/loop.apk",
                        bodyStream = null,
                    )
                },
                onProgress = {},
            )
            assertNull("Redirect loop exceeding max hops must fail", loopRedirect)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun isNewer_comparesDottedVersionsCorrectly() {
        assertTrue(GitHubReleaseClient.isNewer("1.4.0", "1.3.4"))
        assertTrue(GitHubReleaseClient.isNewer("2.0", "1.9.9"))
        assertFalse(GitHubReleaseClient.isNewer("1.3.4", "1.3.4"))
        assertFalse(GitHubReleaseClient.isNewer("1.3.3", "1.3.4"))
    }
}
