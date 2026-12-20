package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import io.github.saltmango.navbeam.update.AppUpdateState
import io.github.saltmango.navbeam.update.GitHubRelease
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface AppUpdatePort {
    val state: StateFlow<AppUpdateState>
    fun currentVersionName(): String
    fun getAutoCheckUpdates(): Boolean
    fun setAutoCheckUpdates(enabled: Boolean)
    fun getSkippedUpdateTag(): String
    fun setSkippedUpdateTag(tag: String)
    fun checkForUpdates()
    fun downloadUpdate(release: GitHubRelease)
    fun cancelDownload()
    fun dismissError()
    fun canInstallPackages(): Boolean
    fun installPermissionSettingsIntent(forActivityResult: Boolean = false): Intent
    fun fallbackInstallPermissionSettingsIntent(forActivityResult: Boolean = false): Intent = Intent()
    fun launchInstall(apkPath: String): Boolean
    fun openReleaseUrl(url: String): Boolean
}

object NoOpAppUpdatePort : AppUpdatePort {
    override val state: StateFlow<AppUpdateState> = MutableStateFlow(AppUpdateState.Idle)
    override fun currentVersionName(): String = "0"
    override fun getAutoCheckUpdates(): Boolean = false
    override fun setAutoCheckUpdates(enabled: Boolean) {}
    override fun getSkippedUpdateTag(): String = ""
    override fun setSkippedUpdateTag(tag: String) {}
    override fun checkForUpdates() {}
    override fun downloadUpdate(release: GitHubRelease) {}
    override fun cancelDownload() {}
    override fun dismissError() {}
    override fun canInstallPackages(): Boolean = false
    override fun installPermissionSettingsIntent(forActivityResult: Boolean): Intent = Intent()
    override fun launchInstall(apkPath: String): Boolean = false
    override fun openReleaseUrl(url: String): Boolean = false
}
