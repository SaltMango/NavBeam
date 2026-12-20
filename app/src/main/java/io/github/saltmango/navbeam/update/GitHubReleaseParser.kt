package io.github.saltmango.navbeam.update

import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.Locale

/**
 * Parses and validates GitHub Releases API payloads for `SaltMango/NavBeam`.
 */
object GitHubReleaseParser {
    const val REPO_OWNER = "SaltMango"
    const val REPO_NAME = "NavBeam"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val MAX_APK_BYTES: Long = 250L * 1024L * 1024L
    private const val MAX_BODY_CHARS = 16_000

    private val ALLOWED_GITHUB_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    private val SAFE_APK_NAME_REGEX = Regex("^[A-Za-z0-9._-]+\\.apk$", RegexOption.IGNORE_CASE)
    private val SHA256_TOKEN_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun isAllowedGitHubUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URL(rawUrl.trim()) }.getOrNull() ?: return false
        if (!parsed.protocol.equals("https", ignoreCase = true)) return false
        if (!parsed.userInfo.isNullOrEmpty()) return false
        if (parsed.port != -1 && parsed.port != 443) return false
        return parsed.host.lowercase(Locale.US) in ALLOWED_GITHUB_HOSTS
    }

    fun sanitizeApkFileName(rawName: String): String {
        val trimmed = rawName.trim()
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..")) {
            return "NavBeam-update.apk"
        }
        return if (SAFE_APK_NAME_REGEX.matches(trimmed)) {
            trimmed
        } else {
            "NavBeam-update.apk"
        }
    }

    fun parseSha256Text(rawText: String, expectedApkName: String? = null): String? {
        val lines = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return null

        val parsedEntries = lines.mapNotNull { line ->
            val parts = line.split(Regex("\\s+"), limit = 2)
            val hash = parts.firstOrNull()?.trim() ?: return@mapNotNull null
            if (!SHA256_TOKEN_REGEX.matches(hash)) return@mapNotNull null
            val fileName = parts.getOrNull(1)?.trim()?.removePrefix("*")?.substringAfterLast('/')
            hash.lowercase(Locale.US) to fileName
        }
        if (parsedEntries.isEmpty()) return null

        if (!expectedApkName.isNullOrBlank()) {
            val matched = parsedEntries.firstOrNull { (_, fileName) ->
                fileName != null && fileName.equals(expectedApkName, ignoreCase = true)
            }
            if (matched != null) return matched.first
        }
        return parsedEntries.first().first
    }

    fun parseLatestRelease(rawJson: String): GitHubRelease {
        val root = try {
            JSONObject(rawJson)
        } catch (e: Exception) {
            throw IOException("Invalid GitHub release JSON.", e)
        }

        if (root.optBoolean("draft", false)) {
            throw IOException("Latest GitHub release is still a draft.")
        }
        if (root.optBoolean("prerelease", false)) {
            throw IOException("Latest GitHub release is a pre-release.")
        }

        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isEmpty()) {
            throw IOException("GitHub release is missing tag_name.")
        }
        val versionName = AppVersionComparator.normalizeVersion(tagName)
        if (versionName.isEmpty()) {
            throw IOException("GitHub release has invalid version tag: $tagName")
        }

        val releaseName = root.optString("name", "").trim().ifBlank { "NavBeam $tagName" }
        val body = root.optString("body", "")
            .replace("\r\n", "\n")
            .trim()
            .take(MAX_BODY_CHARS)
        val rawHtmlUrl = root.optString("html_url", "").trim()
        val htmlUrl = if (isAllowedGitHubUrl(rawHtmlUrl)) rawHtmlUrl else RELEASES_PAGE_URL
        val publishedAt = root.optString("published_at", "").trim()

        val assetsArray = root.optJSONArray("assets")
            ?: throw IOException("Release $tagName has no downloadable assets.")

        val validAssets = ArrayList<ReleaseAsset>(assetsArray.length())
        for (i in 0 until assetsArray.length()) {
            val obj = assetsArray.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            val url = obj.optString("browser_download_url", "").trim()
            val size = obj.optLong("size", -1L)
            if (name.isEmpty() || !isAllowedGitHubUrl(url)) continue
            validAssets += ReleaseAsset(name = name, downloadUrl = url, sizeBytes = size)
        }

        val apkCandidates = validAssets.filter { asset ->
            asset.name.endsWith(".apk", ignoreCase = true) &&
                asset.sizeBytes in 1L..MAX_APK_BYTES
        }
        val apkAsset = apkCandidates.firstOrNull {
            it.name.startsWith("NavBeam-", ignoreCase = true)
        } ?: apkCandidates.firstOrNull()
            ?: throw IOException("Release $tagName does not contain a valid APK asset.")

        val sha256Asset = validAssets.firstOrNull {
            it.name.equals("${apkAsset.name}.sha256", ignoreCase = true) &&
                it.sizeBytes in 1L..64L * 1024L
        } ?: validAssets.firstOrNull {
            it.name.endsWith(".sha256", ignoreCase = true) &&
                it.sizeBytes in 1L..64L * 1024L
        }

        return GitHubRelease(
            tagName = tagName,
            versionName = versionName,
            name = releaseName,
            body = body,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
            apkAsset = apkAsset,
            sha256Asset = sha256Asset,
        )
    }
}
