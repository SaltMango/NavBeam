package io.github.saltmango.navbeam.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.saltmango.navbeam.BuildConfig
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.core.LogRedactor
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Consolidated local-only diagnostics, build fingerprint, and telemetry store.
 *
 * Writes append-only, PII-free logs under `<filesDir>/diag` (internal app-private storage)
 * and computes the installed APK's SHA-12 fingerprint so ride/crash exports match builds 1:1.
 * No telemetry ever leaves the device unless the rider explicitly exports or shares a bundle.
 */
object DiagLogStore {
    private const val TAG = "DiagLogStore"
    private const val KEEP_RIDE_FILES = 12
    private const val MAX_LOG_BYTES = 512L * 1024L
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val dayStamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val lock = Any()

    @Volatile private var dir: File? = null
    @Volatile private var file: File? = null
    @Volatile private var sessionStartMs = 0L
    @Volatile private var cachedApkSha12: String? = null

    data class DiagSummary(
        val fileCount: Int,
        val crashCount: Int,
        val rideCount: Int,
        val totalBytes: Long,
    )

    /** First 12 hex of SHA-256 over the installed APK. Returns `"unknown"` if unreadable. */
    fun apkSha12(context: Context): String =
        cachedApkSha12 ?: synchronized(lock) {
            cachedApkSha12 ?: runCatching { computeApkSha12(context) }
                .getOrDefault("unknown")
                .also { cachedApkSha12 = it }
        }

    /** Warm the APK SHA-12 cache on the IO dispatcher during startup. */
    fun warmApkSha12(context: Context, scope: CoroutineScope, dispatchers: AppDispatchers) {
        val app = context.applicationContext
        scope.launch(dispatchers.io) { apkSha12(app) }
    }

    private fun computeApkSha12(context: Context): String {
        val apk = File(context.applicationInfo.sourceDir)
        val md = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(12)
    }

    fun diagDir(context: Context): File =
        dir ?: synchronized(lock) {
            dir ?: File(context.applicationContext.filesDir, "diag")
                .apply { mkdirs() }
                .also { dir = it }
        }

    fun init(context: Context) {
        runCatching { diagDir(context) }
    }

    /** Open a fresh ride session file and rotate older ride logs. */
    fun start(reason: String) {
        val d = dir ?: return
        synchronized(lock) {
            sessionStartMs = System.currentTimeMillis()
            val stamp = dayStamp.format(Date(sessionStartMs))
            file = File(d, "ride-$stamp.log")
            rotateRides(d)
            raw("==== session start: $reason — ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) ====")
        }
    }

    /** Record one redacted event stamped with wall clock + offset from active ride start. */
    fun log(tag: String, msg: String) {
        if (file == null) return
        val clean = LogRedactor.redact(msg)
        synchronized(lock) {
            val rel = if (sessionStartMs > 0) "+%6dms".format(System.currentTimeMillis() - sessionStartMs) else "         "
            raw("$rel  [$tag] $clean")
        }
    }

    fun stop(reason: String) {
        if (file == null) return
        synchronized(lock) {
            raw("==== session end: $reason ====")
            file = null
        }
    }

    fun logScreen(name: String) {
        AppLog.d(TAG) { "screen: $name" }
    }

    fun logEvent(name: String, details: String = "") {
        val cleanDetails = LogRedactor.redact(details)
        val line = if (cleanDetails.isBlank()) name else "$name ($cleanDetails)"
        log("event", line)
        AppLog.d(TAG) { if (details.isEmpty()) "event: $name" else "event: $name ($cleanDetails)" }
        val d = dir ?: return
        synchronized(lock) {
            appendRolling(File(d, "events.log"), "${timestamp()}  $line\n")
        }
    }

    fun logEvent(name: String, vararg params: Pair<String, Any?>) = runCatching {
        val details = params
            .filter { it.second != null }
            .joinToString(", ") { (k, v) -> "$k=$v" }
        logEvent(name, details)
    }.onFailure { Log.v(TAG, "logEvent failed: ${it.message}") }.let { Unit }

    fun appendNonFatal(where: String?, t: Throwable) {
        val safeMsg = LogRedactor.redact(t.message.orEmpty())
        val summary = "${where ?: "caught"}: ${t.javaClass.name}: $safeMsg"
        log("nonfatal", summary)
        val d = dir ?: return
        val stack = LogRedactor.redact(StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString())
        synchronized(lock) {
            val entry = buildString {
                appendLine("=== ${timestamp()} | $summary ===")
                appendLine(stack.trimEnd())
                appendLine()
            }
            appendRolling(File(d, "nonfatal.log"), entry)
        }
    }

    fun recordNonFatal(t: Throwable, where: String? = null) = runCatching {
        Log.w(TAG, where ?: t.message ?: t.javaClass.simpleName, t)
        appendNonFatal(where, t)
    }.onFailure { Log.v(TAG, "recordNonFatal failed: ${it.message}") }.let { Unit }

    fun summary(context: Context): DiagSummary = runCatching {
        val d = diagDir(context)
        val files = d.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        var crashes = 0
        var rides = 0
        var bytes = 0L
        for (f in files) {
            bytes += f.length()
            when {
                f.name.startsWith("crash-") -> crashes++
                f.name.startsWith("ride-") -> rides++
            }
        }
        DiagSummary(
            fileCount = files.size,
            crashCount = crashes,
            rideCount = rides,
            totalBytes = bytes,
        )
    }.getOrDefault(DiagSummary(0, 0, 0, 0L))

    /**
     * Bundle anonymized device metadata, ride performance CSV, and all local diagnostic/crash/ride logs
     * into `<cacheDir>/diag/navbeam-diag-<stamp>.zip` for sharing via `FileProvider` or `Downloads/NavBeam/`.
     */
    fun exportZip(
        context: Context,
        perfCsv: String = DiagExporter.buildAnonymousPerfCsv(context),
    ): File? = runCatching {
        val app = context.applicationContext
        val d = diagDir(app)
        val exportDir = File(app.cacheDir, "diag").apply { mkdirs() }
        exportDir.listFiles()?.forEach { runCatching { it.delete() } }

        val stamp = dayStamp.format(Date())
        val zipFile = File(exportDir, "navbeam-diag-$stamp.zip")
        val logFiles = synchronized(lock) {
            d.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && it.length() > 0L }
                ?.sortedBy { it.name }
                ?.toList()
                .orEmpty()
        }

        val profile = DashProfileRepository.activeProfile.value
        val deviceSummary = buildString {
            appendLine("NavBeam Diagnostic Bundle (Anonymized)")
            appendLine("exported_at=${timestamp()}")
            appendLine("app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) debug=${BuildConfig.DEBUG}")
            appendLine("apk_sha12=${apkSha12(app)}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("android=${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
            appendLine(
                "profile_configured=${profile.isConfigured} dims=${profile.display.width}x${profile.display.height} " +
                    "shape=${profile.display.shape} auth=${profile.protocol.authType}"
            )
            appendLine("files=${logFiles.size}")
        }

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            zos.putEntryText("device-summary.txt", deviceSummary)
            if (perfCsv.isNotBlank()) {
                zos.putEntryText("ride-metrics.csv", perfCsv)
            }
            for (f in logFiles) {
                zos.putNextEntry(ZipEntry(f.name))
                if (f.name.endsWith(".log") || f.name.endsWith(".txt")) {
                    val redacted = LogRedactor.redact(f.readText(Charsets.UTF_8))
                    zos.write(redacted.toByteArray(Charsets.UTF_8))
                } else {
                    f.inputStream().use { it.copyTo(zos) }
                }
                zos.closeEntry()
            }
        }
        zipFile
    }.getOrNull()

    /** Delete all stored diagnostic, ride, crash, and exported zip files. */
    fun clearLogs(context: Context): Int = synchronized(lock) {
        file = null
        var deleted = 0
        val d = diagDir(context)
        d.listFiles()?.forEach { f ->
            if (f.isFile && runCatching { f.delete() }.getOrDefault(false)) deleted++
        }
        File(context.applicationContext.cacheDir, "diag").listFiles()?.forEach { f ->
            if (f.isFile) runCatching { f.delete() }
        }
        deleted
    }

    private fun ZipOutputStream.putEntryText(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun timestamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    private fun raw(line: String) {
        val f = file ?: return
        runCatching { f.appendText("${clock.format(Date())}  $line\n") }
    }

    private fun appendRolling(target: File, text: String) {
        runCatching {
            if (target.exists() && target.length() >= MAX_LOG_BYTES) {
                val backup = File(target.parentFile, target.name.replace(".log", ".prev.log"))
                backup.delete()
                target.renameTo(backup)
            }
            target.appendText(text)
        }
    }

    private fun rotateRides(d: File) {
        val logs = d.listFiles { x -> x.name.startsWith("ride-") && x.name.endsWith(".log") } ?: return
        if (logs.size <= KEEP_RIDE_FILES) return
        logs.sortedBy { it.lastModified() }.dropLast(KEEP_RIDE_FILES).forEach { runCatching { it.delete() } }
    }
}
