package io.github.saltmango.navbeam.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.LogRedactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Captures WHY the process last died — including native/ANR deaths [CrashGuard] can't see.
 * Android's [ApplicationExitInfo] (API 30+) records the reason for each recent process exit
 * and saves tombstones/traces locally under `diag/crash-exit-*.log`.
 */
@android.annotation.SuppressLint("NewApi", "InlinedApi")
object ExitInfoCollector {

    private const val TAG = "ExitInfoCollector"
    private const val KEEP_FILES = 20
    private const val PREFS = "navbeam_exitinfo"
    private const val KEY_LAST_TS = "last_exit_ts"

    fun arm(
        context: Context,
        scope: CoroutineScope,
        dispatchers: AppDispatchers = AppDispatchers,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val app = context.applicationContext
        scope.launch(dispatchers.io) {
            runCatching {
                val am = app.getSystemService(ActivityManager::class.java) ?: return@runCatching
                am.setProcessStateSummary(DiagLogStore.apkSha12(app).toByteArray(Charsets.UTF_8))
            }.onFailure { Log.w(TAG, "arm failed: ${it.message}") }
        }
    }

    fun collect(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(KEY_LAST_TS, 0L)
            val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            val dir = DiagLogStore.diagDir(context)
            var newest = lastSeen

            for (info in infos) {
                if (info.timestamp <= lastSeen) continue
                newest = maxOf(newest, info.timestamp)
                if (info.reason !in INTERESTING) continue
                runCatching { writeExit(context, dir, info) }
                    .onFailure { Log.w(TAG, "write exit failed: ${it.message}") }
            }
            rotate(dir)
            prefs.edit().putLong(KEY_LAST_TS, newest).apply()
        }.onFailure { Log.w(TAG, "collect failed: ${it.message}") }
    }

    private val INTERESTING = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
    )

    private fun writeExit(context: Context, dir: File, info: ApplicationExitInfo) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(info.timestamp))
        val trace = runCatching {
            info.traceInputStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull()

        val crashedBuild = runCatching {
            info.processStateSummary?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "unknown"

        val text = LogRedactor.redact(
            buildString {
                appendLine("=== NavBeam process exit (ApplicationExitInfo) ===")
                appendLine("when=$stamp (${info.timestamp})")
                appendLine("exception=${reasonName(info.reason)} — ${info.description ?: ""}")
                appendLine("importance=${info.importance} status=${info.status}")
                appendLine("apk=$crashedBuild")
                appendLine("collected-by=${DiagLogStore.apkSha12(context)}")
                appendLine("app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("android=${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
                if (trace != null) {
                    appendLine()
                    appendLine("--- trace / tombstone ---")
                    append(trace)
                }
            }
        )
        File(dir, "crash-exit-$stamp.log").writeText(text)
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "JVM_CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY_KILL"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        else -> "REASON_$reason"
    }

    private fun rotate(dir: File) {
        val logs = dir.listFiles { f -> f.name.startsWith("crash-exit-") && f.name.endsWith(".log") } ?: return
        if (logs.size <= KEEP_FILES) return
        logs.sortedBy { it.lastModified() }.dropLast(KEEP_FILES).forEach { runCatching { it.delete() } }
    }
}
