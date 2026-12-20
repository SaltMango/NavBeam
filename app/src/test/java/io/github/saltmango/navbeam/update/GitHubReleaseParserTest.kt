package io.github.saltmango.navbeam.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GitHubReleaseParserTest {

    @Test
    fun `parses valid release with apk and sha256 assets`() {
        val json = """
            {
              "tag_name": "v1.3.5",
              "name": "NavBeam v1.3.5",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-20T10:00:00Z",
              "html_url": "https://github.com/SaltMango/NavBeam/releases/tag/v1.3.5",
              "body": "Bug fixes and self-update support.\r\n- Added GitHub updater",
              "assets": [
                {
                  "name": "NavBeam-v1.3.5.apk",
                  "size": 42000000,
                  "browser_download_url": "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk"
                },
                {
                  "name": "NavBeam-v1.3.5.apk.sha256",
                  "size": 90,
                  "browser_download_url": "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseLatestRelease(json)
        assertEquals("v1.3.5", release.tagName)
        assertEquals("1.3.5", release.versionName)
        assertEquals("NavBeam v1.3.5", release.name)
        assertEquals("Bug fixes and self-update support.\n- Added GitHub updater", release.body)
        assertEquals("NavBeam-v1.3.5.apk", release.apkAsset.name)
        assertEquals(42_000_000L, release.apkAsset.sizeBytes)
        assertEquals("NavBeam-v1.3.5.apk.sha256", release.sha256Asset?.name)
    }

    @Test(expected = IOException::class)
    fun `rejects draft release`() {
        val json = """
            {
              "tag_name": "v1.3.5",
              "draft": true,
              "prerelease": false,
              "assets": [
                {
                  "name": "NavBeam-v1.3.5.apk",
                  "size": 1024,
                  "browser_download_url": "https://github.com/SaltMango/NavBeam/releases/download/v1.3.5/NavBeam-v1.3.5.apk"
                }
              ]
            }
        """.trimIndent()
        GitHubReleaseParser.parseLatestRelease(json)
    }

    @Test(expected = IOException::class)
    fun `rejects non-GitHub apk download host`() {
        val json = """
            {
              "tag_name": "v1.3.5",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "NavBeam-v1.3.5.apk",
                  "size": 1024,
                  "browser_download_url": "https://evil.example.com/NavBeam-v1.3.5.apk"
                }
              ]
            }
        """.trimIndent()
        GitHubReleaseParser.parseLatestRelease(json)
    }

    @Test
    fun `isAllowedGitHubUrl enforces https and GitHub domains`() {
        assertTrue(GitHubReleaseParser.isAllowedGitHubUrl("https://api.github.com/repos/SaltMango/NavBeam/releases/latest"))
        assertTrue(GitHubReleaseParser.isAllowedGitHubUrl("https://objects.githubusercontent.com/some/path"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubUrl("http://github.com/SaltMango/NavBeam"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubUrl("https://user@github.com/SaltMango/NavBeam"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubUrl("https://github.com:8443/SaltMango/NavBeam"))
        assertFalse(GitHubReleaseParser.isAllowedGitHubUrl("https://notgithub.com/file.apk"))
    }

    @Test
    fun `sanitizeApkFileName prevents path traversal`() {
        assertEquals("NavBeam-v1.3.5.apk", GitHubReleaseParser.sanitizeApkFileName("NavBeam-v1.3.5.apk"))
        assertEquals("NavBeam-update.apk", GitHubReleaseParser.sanitizeApkFileName("../../evil.apk"))
        assertEquals("NavBeam-update.apk", GitHubReleaseParser.sanitizeApkFileName("bad name.zip"))
    }

    @Test
    fun `parseSha256Text extracts matching digest from sha256sum format`() {
        val hashA = "a".repeat(64)
        val hashB = "B".repeat(64)
        val content = """
            $hashA  other-file.apk
            $hashB  NavBeam-v1.3.5.apk
        """.trimIndent()

        assertEquals(
            hashB.lowercase(),
            GitHubReleaseParser.parseSha256Text(content, expectedApkName = "NavBeam-v1.3.5.apk"),
        )
        assertEquals(
            hashA,
            GitHubReleaseParser.parseSha256Text(hashA),
        )
        assertNull(GitHubReleaseParser.parseSha256Text("not-a-sha256"))
    }
}
