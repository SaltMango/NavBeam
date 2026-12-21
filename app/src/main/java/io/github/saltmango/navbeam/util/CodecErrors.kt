package io.github.saltmango.navbeam.util

import android.media.MediaCodec

/**
 * Formats codec failure details (including [MediaCodec.CodecException] error code, recoverable/transient flags,
 * and driver diagnostics) for diagnostics logs. All accessed fields are available since API 23 (`minSdk = 29`).
 */
object CodecErrors {
    /** Extracted fields of a [MediaCodec.CodecException]. */
    data class Detail(val errorCode: Int, val recoverable: Boolean, val transient: Boolean, val diagnosticInfo: String?)

    fun describe(error: Throwable, codecName: String? = null): String =
        describe(error.javaClass.simpleName, error.message, detailOf(error), codecName)

    internal fun describe(type: String, message: String?, detail: Detail?, codecName: String?): String {
        val parts = buildList {
            if (codecName != null) add("codec=$codecName")
            if (detail != null) {
                add("errorCode=${detail.errorCode}${codeName(detail.errorCode)}")
                add("recoverable=${detail.recoverable}")
                add("transient=${detail.transient}")
                add("kind=${kind(detail)}")
                add("diagnostic=${detail.diagnosticInfo?.trim()?.take(MAX_DIAGNOSTIC)?.ifEmpty { null } ?: "-"}")
            }
        }
        val head = if (message.isNullOrEmpty()) type else "$type: $message"
        return if (parts.isEmpty()) head else "$head [${parts.joinToString(" ")}]"
    }

    internal fun kind(detail: Detail): String = when {
        detail.transient -> "transient(try-again-later)"
        detail.recoverable -> "recoverable(stop-configure-start)"
        else -> "fatal(release)"
    }

    /** Walks [error] and its cause chain up to [MAX_CAUSES] levels to locate a [MediaCodec.CodecException]. */
    fun detailOf(error: Throwable?): Detail? {
        var current = error
        var depth = 0
        while (current != null && depth < MAX_CAUSES) {
            if (current is MediaCodec.CodecException) {
                return Detail(current.errorCode, current.isRecoverable, current.isTransient, current.diagnosticInfo)
            }
            current = current.cause
            depth++
        }
        return null
    }

    private fun codeName(code: Int): String = when (code) {
        ERROR_INSUFFICIENT_RESOURCE -> "(insufficient resource)"
        ERROR_RECLAIMED -> "(reclaimed)"
        else -> ""
    }

    private const val ERROR_INSUFFICIENT_RESOURCE = MediaCodec.CodecException.ERROR_INSUFFICIENT_RESOURCE
    private const val ERROR_RECLAIMED = MediaCodec.CodecException.ERROR_RECLAIMED
    private const val MAX_CAUSES = 4
    private const val MAX_DIAGNOSTIC = 160
}
