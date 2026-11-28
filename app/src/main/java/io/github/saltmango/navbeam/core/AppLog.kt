package io.github.saltmango.navbeam.core

/**
 * Platform-independent logging and non-sensitive diagnostic event sink.
 *
 * Pure-Kotlin packages depend exclusively on [AppLog] so they never import `android.util.Log`
 * or concrete diagnostics storage. In release builds [debugEnabled] stays `false`, so [d] and
 * [i] lambdas are never evaluated and sensitive telemetry never reaches logcat.
 */
interface AppLogger {
    fun d(tag: String, msg: String)
    fun i(tag: String, msg: String)
    fun w(tag: String, msg: String, tr: Throwable? = null)
    fun e(tag: String, msg: String, tr: Throwable? = null)
    fun diag(category: String, msg: String) {}
    fun event(name: String, details: String = "") {}
    fun nonFatal(where: String?, tr: Throwable) {}
}

object StdoutLogger : AppLogger {
    override fun d(tag: String, msg: String) {}
    override fun i(tag: String, msg: String) {}
    override fun w(tag: String, msg: String, tr: Throwable?) {
        println("[$tag] WARN: $msg")
        tr?.printStackTrace()
    }
    override fun e(tag: String, msg: String, tr: Throwable?) {
        System.err.println("[$tag] ERROR: $msg")
        tr?.printStackTrace()
    }
}

object AppLog {
    @Volatile var debugEnabled: Boolean = false
    @Volatile var logger: AppLogger = StdoutLogger

    inline fun d(tag: String, msg: () -> String) {
        if (debugEnabled) logger.d(tag, msg())
    }

    inline fun i(tag: String, msg: () -> String) {
        if (debugEnabled) logger.i(tag, msg())
    }

    inline fun w(tag: String, tr: Throwable? = null, msg: () -> String) {
        logger.w(tag, msg(), tr)
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        logger.w(tag, msg, tr)
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        logger.e(tag, msg, tr)
    }

    fun diag(category: String, msg: String) {
        logger.diag(category, msg)
    }

    fun event(name: String, vararg params: Pair<String, Any?>) {
        val details = params
            .filter { it.second != null }
            .joinToString(", ") { (k, v) -> "$k=$v" }
        logger.event(name, details)
    }

    fun nonFatal(tr: Throwable, where: String? = null) {
        logger.nonFatal(where, tr)
    }
}
