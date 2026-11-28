package io.github.saltmango.navbeam.diagnostics

import android.util.Log
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.data.RideDiagnostics

/**
 * 100% local diagnostics & telemetry facade.
 * Events and handled exceptions stay strictly on-device inside [RideDiagnostics] logs.
 */
object Telemetry {
    private const val TAG = "Telemetry"

    fun logScreen(name: String) {
        AppLog.d(TAG) { "screen: $name" }
    }

    fun logEvent(name: String, vararg params: Pair<String, Any?>) = runCatching {
        val details = params
            .filter { it.second != null }
            .joinToString(", ") { (k, v) -> "$k=$v" }
        RideDiagnostics.logEvent(name, details)
        AppLog.d(TAG) { if (details.isEmpty()) "event: $name" else "event: $name ($details)" }
    }.onFailure { Log.v(TAG, "logEvent failed: ${it.message}") }.let { Unit }

    fun recordNonFatal(t: Throwable, where: String? = null) = runCatching {
        Log.w(TAG, where ?: t.message ?: t.javaClass.simpleName, t)
        RideDiagnostics.appendNonFatal(where, t)
    }.onFailure { Log.v(TAG, "recordNonFatal failed: ${it.message}") }.let { Unit }
}
