// Follows open-headunit (AGPL-3.0), commit 93c065dd, and Re-android-auto.
package io.github.saltmango.navbeam.aa

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Utilities for inspecting the installed Android Auto package and opening its settings screen
 * (with automatic fallback to the system App Info page if OEM/OS restrictions block direct launch).
 */
object AndroidAuto {
    const val PACKAGE = AaPackageStatus.GEARHEAD_PACKAGE
    private const val SETTINGS_ACTIVITY = "$PACKAGE.companion.settings.DefaultSettingsActivity"

    enum class Opened { ANDROID_AUTO_SETTINGS, APP_DETAILS, NOTHING }

    /**
     * Whether Android Auto [version] is 17.3 or older, which dials the head unit ([AaCallsIn])
     * instead of listening on a head unit server port (17.4+).
     */
    fun dialsIn(version: String?): Boolean {
        val numbers = version?.takeWhile { it.isDigit() || it == '.' }
            ?.split('.')
            ?.mapNotNull { it.toIntOrNull() }
            ?: return false
        val major = numbers.getOrNull(0) ?: return false
        val minor = numbers.getOrNull(1) ?: 0
        return major < 17 || (major == 17 && minor < 4)
    }

    fun describe(version: String?): String =
        if (version == null) "Android Auto is not installed" else "Android Auto $version is installed"

    fun openSettings(
        context: Context,
        start: (Intent) -> Unit = context::startActivity,
        say: (String) -> Unit = {},
    ): Opened = open(start, say)

    internal fun open(
        start: (Intent) -> Unit,
        say: (String) -> Unit = {},
        own: () -> Intent = ::settingsIntent,
        details: () -> Intent = ::detailsIntent,
    ): Opened {
        val ownFailure = failure(own(), start)
        if (ownFailure == null) return Opened.ANDROID_AUTO_SETTINGS
        val detailsFailure = failure(details(), start)
        say(planBLine(ownFailure, detailsFailure))
        return if (detailsFailure == null) Opened.APP_DETAILS else Opened.NOTHING
    }

    fun settingsIntent(): Intent =
        Intent().setClassName(PACKAGE, SETTINGS_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun detailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", PACKAGE, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    internal fun failure(intent: Intent, start: (Intent) -> Unit): String? = try {
        start(intent)
        null
    } catch (e: ActivityNotFoundException) {
        e.javaClass.simpleName
    } catch (e: SecurityException) {
        e.javaClass.simpleName
    }
}

internal fun planBLine(ownFailure: String, detailsFailure: String?): String {
    val second = if (detailsFailure == null) {
        "system app details opened instead (plan B)"
    } else {
        "system app details failed too ($detailsFailure)"
    }
    return "Android Auto settings did not open ($ownFailure): $second"
}
