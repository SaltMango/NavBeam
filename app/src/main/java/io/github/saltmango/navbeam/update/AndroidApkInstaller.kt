package io.github.saltmango.navbeam.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

/**
 * Validates downloaded APKs against the installed package identity and launches Android's
 * package installer via [FileProvider].
 */
class AndroidApkInstaller(
    context: Context,
) {
    private val appContext = context.applicationContext

    fun canInstallPackages(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    fun installPermissionSettingsIntent(forActivityResult: Boolean = false): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${appContext.packageName}".toUri(),
        ).apply {
            if (!forActivityResult) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun fallbackInstallPermissionSettingsIntent(forActivityResult: Boolean = false): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            if (!forActivityResult) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun isValidNavBeamApk(apkFile: File): Boolean = runCatching {
        if (!apkFile.isFile || apkFile.length() <= 0L) return@runCatching false
        val pm = appContext.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }
        info?.packageName == appContext.packageName
    }.getOrDefault(false)

    fun createInstallIntent(apkFile: File): Intent {
        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchInstall(apkPath: String): Boolean = runCatching {
        val file = File(apkPath)
        if (!file.isFile) return@runCatching false
        appContext.startActivity(createInstallIntent(file))
        true
    }.getOrDefault(false)
}
