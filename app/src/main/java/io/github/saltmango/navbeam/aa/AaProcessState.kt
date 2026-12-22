package io.github.saltmango.navbeam.aa

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.PowerManager

/**
 * Reads Android Auto package/battery/process state when a handshake goes unanswered (mute server),
 * so frozen/restricted-battery causes are clearly visible in diagnostics.
 */
@Suppress("TooManyFunctions")
internal object AaProcessState {
    data class Proc(val name: String, val importance: Int)

    data class Reading(
        val version: String? = null,
        val installed: Boolean? = null,
        val updatedAgoMs: Long? = null,
        val stopped: Boolean? = null,
        val enabled: Boolean? = null,
        val batteryExempt: Boolean? = null,
        val backgroundMode: Int? = null,
        val processes: List<Proc>? = null,
        val interactive: Boolean? = null,
        val locked: Boolean? = null,
        val dozing: Boolean? = null,
        val powerSave: Boolean? = null,
    )

    data class Mute(
        val inARow: Int,
        val mutedMs: Long,
        val sinceGoodEndMs: Long?,
        val port: Int,
        val ownPackage: String,
    )

    fun line(mute: Mute, reading: Reading): String =
        "${head(mute)}; the head unit server on port ${mute.port} accepted this dial; ${app(reading)}; " +
            "${processes(reading.processes, mute.ownPackage)}; ${lastGoodSession(mute.sinceGoodEndMs)}; ${phone(reading)}; $UNREADABLE"

    @Suppress("TooGenericExceptionCaught")
    fun report(mute: Mute, read: () -> Reading, say: (String) -> Unit) {
        val text = try {
            line(mute, read())
        } catch (e: RuntimeException) {
            "${head(mute)}; state could not be read (${e.javaClass.simpleName})"
        }
        say(text)
    }

    private fun head(mute: Mute) =
        "Android Auto answered nothing to the version request (handshake ${mute.inARow} in a row, " +
            "${seconds(mute.mutedMs)} after server accepted connection)"

    fun read(context: Context, nowWallMs: Long = System.currentTimeMillis()): Reading {
        val info = runCatching { context.packageManager.getPackageInfo(AndroidAuto.PACKAGE, 0) }.getOrNull()
        val app = info?.applicationInfo
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return Reading(
            installed = info != null,
            version = info?.versionName,
            updatedAgoMs = info?.let { (nowWallMs - it.lastUpdateTime).takeIf { ago -> ago >= 0 } },
            stopped = app?.let { (it.flags and ApplicationInfo.FLAG_STOPPED) != 0 },
            enabled = app?.enabled,
            batteryExempt = runCatching { power?.isIgnoringBatteryOptimizations(AndroidAuto.PACKAGE) }.getOrNull(),
            backgroundMode = app?.let { backgroundMode(context, it.uid) },
            processes = runCatching {
                context.getSystemService(ActivityManager::class.java)
                    ?.runningAppProcesses
                    ?.map { Proc(it.processName, it.importance) }
            }.getOrNull(),
            interactive = runCatching { power?.isInteractive }.getOrNull(),
            locked = runCatching { keyguard?.isKeyguardLocked }.getOrNull(),
            dozing = runCatching { power?.isDeviceIdleMode }.getOrNull(),
            powerSave = runCatching { power?.isPowerSaveMode }.getOrNull(),
        )
    }

    @Suppress("DEPRECATION")
    private fun backgroundMode(context: Context, uid: Int): Int? = runCatching {
        context.getSystemService(AppOpsManager::class.java)
            ?.unsafeCheckOpRawNoThrow(OP_RUN_ANY_IN_BACKGROUND, uid, AndroidAuto.PACKAGE)
    }.getOrNull()

    private fun app(r: Reading): String {
        if (r.installed == false) return "Android Auto is not installed"
        val parts = buildList {
            add("Android Auto ${r.version ?: "(version not readable)"}")
            r.updatedAgoMs?.let { add("updated ${agoWords(it)} ago") }
            add("stopped state ${yesNo(r.stopped)}")
            if (r.enabled == false) add("disabled")
            add("battery optimization exempt ${yesNo(r.batteryExempt)}")
            add("background op ${backgroundWords(r.backgroundMode)}")
        }
        return parts.joinToString(", ")
    }

    internal fun processes(list: List<Proc>?, ownPackage: String): String {
        if (list == null) return "processes: unreadable"
        val aa = list.filter { it.name == AndroidAuto.PACKAGE || it.name.startsWith(AndroidAuto.PACKAGE + ":") }
        if (aa.isNotEmpty()) {
            return "processes: " + aa.joinToString(", ") { "${shortName(it.name)} ${importanceWords(it.importance)}" }
        }
        val others = list.count { it.name != ownPackage && !it.name.startsWith("$ownPackage:") }
        return if (others == 0) {
            "processes: Android Auto not listed (only own ${list.size} visible)"
        } else {
            "processes: Android Auto has none among $others other processes listed"
        }
    }

    private fun shortName(name: String) = name.removePrefix(AndroidAuto.PACKAGE).removePrefix(":").ifEmpty { "main" }

    private fun lastGoodSession(sinceMs: Long?): String =
        if (sinceMs == null) "no prior answered session end known" else "last answered session ended ${agoWords(sinceMs)} ago"

    private fun phone(r: Reading): String =
        "screen ${onOff(r.interactive)}, ${word(r.locked, "locked", "unlocked")}, doze ${onOff(r.dozing)}, battery saver ${onOff(r.powerSave)}"

    internal fun importanceWords(importance: Int): String = when (importance) {
        IMPORTANCE_FOREGROUND -> "foreground"
        IMPORTANCE_FOREGROUND_SERVICE -> "foreground service"
        IMPORTANCE_TOP_SLEEPING -> "top sleeping"
        IMPORTANCE_VISIBLE -> "visible"
        IMPORTANCE_PERCEPTIBLE -> "perceptible"
        IMPORTANCE_CANT_SAVE_STATE -> "can't save state"
        IMPORTANCE_SERVICE -> "service"
        IMPORTANCE_CACHED -> "cached"
        IMPORTANCE_GONE -> "gone"
        else -> "importance $importance"
    }

    internal fun backgroundWords(mode: Int?): String = when (mode) {
        null -> "not readable"
        MODE_ALLOWED -> "allowed"
        MODE_IGNORED -> "ignored (restricted battery)"
        MODE_ERRORED -> "errored"
        MODE_DEFAULT -> "default"
        MODE_FOREGROUND -> "foreground only"
        else -> "mode $mode"
    }

    internal fun agoWords(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / MS_PER_S
        return when {
            s < 2 * S_PER_MIN -> "$s s"
            s < 2 * S_PER_H -> "${s / S_PER_MIN} min"
            s < 2 * S_PER_DAY -> "${s / S_PER_H} h"
            else -> "${s / S_PER_DAY} days"
        }
    }

    private fun seconds(ms: Long) = String.format(java.util.Locale.US, "%.1f s", ms.coerceAtLeast(0L) / MS_PER_S.toDouble())

    private fun word(value: Boolean?, yes: String, no: String) = when (value) {
        true -> yes
        false -> no
        null -> "?"
    }

    private fun yesNo(value: Boolean?) = word(value, "yes", "no")

    private fun onOff(value: Boolean?) = word(value, "on", "off")

    internal const val UNREADABLE =
        "standby bucket and OS freeze state require privileged permissions"

    private const val IMPORTANCE_FOREGROUND = 100
    private const val IMPORTANCE_FOREGROUND_SERVICE = 125
    private const val IMPORTANCE_TOP_SLEEPING = 150
    private const val IMPORTANCE_VISIBLE = 200
    private const val IMPORTANCE_PERCEPTIBLE = 230
    private const val IMPORTANCE_CANT_SAVE_STATE = 270
    private const val IMPORTANCE_SERVICE = 300
    private const val IMPORTANCE_CACHED = 400
    private const val IMPORTANCE_GONE = 1000

    private const val MODE_ALLOWED = 0
    private const val MODE_IGNORED = 1
    private const val MODE_ERRORED = 2
    private const val MODE_DEFAULT = 3
    private const val MODE_FOREGROUND = 4

    private const val OP_RUN_ANY_IN_BACKGROUND = "android:run_any_in_background"

    private const val MS_PER_S = 1_000L
    private const val S_PER_MIN = 60L
    private const val S_PER_H = 3_600L
    private const val S_PER_DAY = 86_400L
}
