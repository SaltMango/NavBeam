package io.github.saltmango.navbeam.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

/**
 * Verifies APK signing-certificate continuity against the installed app and launches
 * Android's `FileProvider` package installer intent.
 */
object ApkInstaller {
    private const val TAG = "ApkInstaller"
    private const val RELEASES_PAGE =
        "https://github.com/SaltMango/NavBeam/releases/latest"

    /**
     * Verifies that [apkFile] has the same package name and at least one matching signing
     * certificate as the currently installed app.
     */
    @Suppress("DEPRECATION")
    internal fun verifyApkSignature(context: Context, apkFile: File): Boolean = runCatching {
        if (!apkFile.isFile) return@runCatching false
        val pm = context.packageManager
        val installedInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return@runCatching false

        if (archiveInfo.packageName != context.packageName) return@runCatching false

        val installedSigners = installedInfo.signingInfo?.let { info ->
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        }?.map { it.toByteArray() }.orEmpty()

        val archiveSigners = archiveInfo.signingInfo?.let { info ->
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        }?.map { it.toByteArray() }.orEmpty()

        signingCertDigestsMatch(installedSigners, archiveSigners)
    }.getOrDefault(false)

    internal fun signingCertDigestsMatch(
        installedSigners: List<ByteArray>,
        archiveSigners: List<ByteArray>,
    ): Boolean {
        if (installedSigners.isEmpty() || archiveSigners.isEmpty()) return false
        val md = MessageDigest.getInstance("SHA-256")
        val installedHashes = installedSigners.map { s ->
            md.digest(s).joinToString("") { "%02x".format(it) }
        }.toSet()
        val archiveHashes = archiveSigners.map { s ->
            md.digest(s).joinToString("") { "%02x".format(it) }
        }.toSet()
        return installedHashes.any { it in archiveHashes }
    }

    /**
     * Hands the downloaded APK to the system package installer.
     *
     * @return false if verification failed or redirected to unknown-sources settings.
     */
    fun install(context: Context, file: File): Boolean {
        if (!verifyApkSignature(context, file)) {
            Log.w(TAG, "Refusing to install unverified update APK")
            file.delete()
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }.onFailure { Log.w(TAG, "install intent failed: ${it.message}") }
        return true
    }

    /** Fallback: open the Releases page in a browser if in-app download/install fails. */
    fun openReleasesPage(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
