package io.github.saltmango.navbeam.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import io.github.saltmango.navbeam.core.AppLog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File
import java.util.concurrent.Executors

object AppUpdateInstallEvents {
    private val _events = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ApkInstallEvent> = _events.asSharedFlow()

    internal fun emit(event: ApkInstallEvent) {
        _events.tryEmit(event)
    }
}

/**
 * Receives `PackageInstaller` session results and post-update `MY_PACKAGE_REPLACED` broadcasts.
 */
class AppUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val pending = goAsync()
            val updatesDir = File(context.applicationContext.cacheDir, "updates")
            val exec = Executors.newSingleThreadExecutor()
            exec.execute {
                try {
                    updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
                } finally {
                    pending.finish()
                    exec.shutdown()
                }
            }
            return
        }

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                if (confirmIntent == null) {
                    AppLog.w(TAG, "PackageInstaller requested user action without EXTRA_INTENT")
                    AppUpdateInstallEvents.emit(
                        ApkInstallEvent.Failed(apkPath, "Android installer confirmation prompt unavailable."),
                    )
                    return
                }
                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val launched = runCatching { context.startActivity(confirmIntent) }.isSuccess
                if (launched) {
                    AppUpdateInstallEvents.emit(ApkInstallEvent.PendingUserAction(apkPath))
                } else {
                    AppLog.w(TAG, "Failed to launch PackageInstaller confirmation activity")
                    AppUpdateInstallEvents.emit(
                        ApkInstallEvent.Failed(apkPath, "Unable to open Android installer confirmation."),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                if (!apkPath.isNullOrBlank()) {
                    runCatching { File(apkPath).delete() }
                    runCatching { File("$apkPath.verified").delete() }
                }
                AppUpdateInstallEvents.emit(ApkInstallEvent.Succeeded(apkPath))
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdateInstallEvents.emit(ApkInstallEvent.Cancelled(apkPath))
            }

            else -> {
                val friendly = formatFailureMessage(status, rawMessage)
                AppLog.w(TAG, "PackageInstaller failed (status=$status): $rawMessage")
                AppUpdateInstallEvents.emit(ApkInstallEvent.Failed(apkPath, friendly))
            }
        }
    }

    companion object {
        private const val TAG = "AppUpdateInstallRx"
        const val EXTRA_APK_PATH = "extra_apk_path"

        internal fun formatFailureMessage(status: Int, rawMessage: String?): String = when (status) {
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "Update conflicts with the installed app (signing key mismatch or lower versionCode)."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "Not enough storage space to install the update."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                "Installation was blocked by device security policy."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "Downloaded APK package is invalid or corrupted."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "This update is incompatible with this device."
            else ->
                rawMessage?.takeIf { it.isNotBlank() } ?: "App update installation failed (code $status)."
        }
    }
}
