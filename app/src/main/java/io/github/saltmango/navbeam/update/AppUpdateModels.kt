package io.github.saltmango.navbeam.update

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class GitHubRelease(
    val tagName: String,
    val versionName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val publishedAt: String,
    val apkAsset: ReleaseAsset,
    val sha256Asset: ReleaseAsset? = null,
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(
        val currentVersion: String,
        val checkedAtMs: Long,
    ) : AppUpdateState
    data class Available(val release: GitHubRelease) : AppUpdateState
    data class Downloading(
        val release: GitHubRelease,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdateState
    data class ReadyToInstall(
        val release: GitHubRelease,
        val apkPath: String,
        val sha256Verified: Boolean,
    ) : AppUpdateState
    data class Installing(
        val release: GitHubRelease,
        val apkPath: String,
        val sha256Verified: Boolean,
    ) : AppUpdateState
    data class Error(
        val message: String,
        val release: GitHubRelease? = null,
    ) : AppUpdateState
}

sealed interface ApkInstallEvent {
    val apkPath: String?

    data class PendingUserAction(override val apkPath: String?) : ApkInstallEvent
    data class Succeeded(override val apkPath: String?) : ApkInstallEvent
    data class Cancelled(override val apkPath: String?) : ApkInstallEvent
    data class Failed(override val apkPath: String?, val message: String) : ApkInstallEvent
}
