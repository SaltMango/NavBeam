package io.github.saltmango.navbeam.core

import android.util.Log
import io.github.saltmango.navbeam.BuildConfig

/**
 * Android [AppLogger] bridge installed at process startup in `NavBeamApplication`.
 * Keeps `core/AppLog.kt` and all pure-Kotlin packages free of `android.util.Log` imports.
 */
object AndroidAppLogger {
    fun install(
        onDiag: (category: String, msg: String) -> Unit = { _, _ -> },
        onEvent: (name: String, details: String) -> Unit = { _, _ -> },
        onNonFatal: (where: String?, tr: Throwable) -> Unit = { _, _ -> },
    ) {
        AppLog.debugEnabled = BuildConfig.DEBUG
        AppLog.logger = object : AppLogger {
            override fun d(tag: String, msg: String) {
                if (BuildConfig.DEBUG && Log.isLoggable(tag.take(23), Log.DEBUG)) {
                    Log.d(tag, msg)
                }
            }

            override fun i(tag: String, msg: String) {
                if (BuildConfig.DEBUG && Log.isLoggable(tag.take(23), Log.INFO)) {
                    Log.i(tag, msg)
                }
            }

            override fun w(tag: String, msg: String, tr: Throwable?) {
                if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg)
            }

            override fun e(tag: String, msg: String, tr: Throwable?) {
                if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
            }

            override fun diag(category: String, msg: String) {
                onDiag(category, msg)
            }

            override fun event(name: String, details: String) {
                onEvent(name, details)
            }

            override fun nonFatal(where: String?, tr: Throwable) {
                onNonFatal(where, tr)
            }
        }
    }
}
