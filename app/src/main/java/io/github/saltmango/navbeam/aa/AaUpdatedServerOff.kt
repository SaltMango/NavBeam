package io.github.saltmango.navbeam.aa

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.core.content.edit

/**
 * Tracks whether an Android Auto app update occurred since the Head Unit Server was last seen
 * accepting connections: Android Auto updates reset developer "Start head unit server" to OFF,
 * leaving users puzzled why projection stopped working.
 */
object AaUpdatedServerOff {
    fun decide(serverWaiting: Boolean, seenOnAt: Long?, updatedAt: Long?): Boolean =
        serverWaiting && seenOnAt != null && updatedAt != null && updatedAt > seenOnAt

    const val LOG_LINE =
        "Android Auto was updated since the head unit server last worked; the update may have turned off 'Start head unit server'"

    fun androidAutoUpdatedAt(context: Context): Long? = runCatching {
        context.packageManager?.getPackageInfo(AndroidAuto.PACKAGE, 0)?.lastUpdateTime
    }.getOrNull()

    fun markSeenOn(context: Context, updatedAt: Long? = androidAutoUpdatedAt(context)) {
        if (updatedAt != null) Seen.open(context).seenOn(updatedAt)
    }

    fun now(context: Context, serverWaiting: Boolean): Boolean =
        decide(serverWaiting, Seen.open(context).seenOnAt(), androidAutoUpdatedAt(context))

    internal class Seen(private val prefs: SharedPreferences) {
        fun seenOnAt(): Long? = if (prefs.contains(KEY)) prefs.getLong(KEY, 0L) else null

        fun seenOn(updatedAt: Long) {
            if (seenOnAt() != updatedAt) prefs.edit { putLong(KEY, updatedAt) }
        }

        companion object {
            private const val NAME = "navbeam_aa_server_seen"
            private const val KEY = "aa_updated_at_when_on"

            fun open(context: Context) = Seen(
                (context.applicationContext ?: context).getSharedPreferences(NAME, Context.MODE_PRIVATE),
            )
        }
    }
}
