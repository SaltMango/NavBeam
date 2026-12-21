package io.github.saltmango.navbeam.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Validates downloaded APKs against the installed package identity and installs updates via
 * Android's [PackageInstaller] session API (`UPDATE_PACKAGES_WITHOUT_USER_ACTION` on API 31+).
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
        if ((!apkFile.isFile) || (apkFile.length() <= 0L)) return@runCatching false
        val pm = appContext.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }
        info?.packageName == appContext.packageName
    }.getOrDefault(defaultValue = false)

    /**
     * Streams [apkFile] into a [PackageInstaller.Session] and commits it for background self-update.
     * Must be invoked on an I/O thread; session status is delivered to [AppUpdateInstallReceiver].
     */
    fun installWithPackageInstaller(apkFile: File): Result<Unit> = runCatching {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            throw IOException("Downloaded update APK is missing.")
        }
        if (!canInstallPackages()) {
            throw SecurityException("Allow \"Install unknown apps\" for NavBeam before updating.")
        }
        if (!isValidNavBeamApk(apkFile)) {
            throw SecurityException("Downloaded file is not a valid NavBeam APK.")
        }

        val packageInstaller = appContext.packageManager.packageInstaller
        packageInstaller.mySessions.forEach { stale ->
            runCatching { packageInstaller.abandonSession(stale.sessionId) }
        }

        val apkSize = apkFile.length()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
            setSize(apkSize)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
            }
        }

        val sessionId = packageInstaller.createSession(params)
        var committed = false
        val session = packageInstaller.openSession(sessionId)
        try {
            session.openWrite(APK_ENTRY_NAME, 0L, apkSize).use { out ->
                FileInputStream(apkFile).use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                session.fsync(out)
            }

            val callbackIntent = Intent(appContext, AppUpdateInstallReceiver::class.java).apply {
                putExtra(AppUpdateInstallReceiver.EXTRA_APK_PATH, apkFile.absolutePath)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                sessionId,
                callbackIntent,
                pendingFlags,
            )

            session.commit(pendingIntent.intentSender)
            committed = true
        } finally {
            if (!committed) {
                runCatching { session.abandon() }
            }
            runCatching { session.close() }
        }
    }

    companion object {
        private const val APK_ENTRY_NAME = "base.apk"
    }
}
