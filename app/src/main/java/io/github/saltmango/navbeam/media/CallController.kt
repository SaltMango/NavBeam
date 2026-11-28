package io.github.saltmango.navbeam.media

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A phone call surfaced from the dialer's CALL-category notification.
 * [incoming] true = ringing (overlay + answer/reject); false = active/ongoing (end only).
 * [answerIntent]/[declineIntent] are the dialer's OWN notification actions — firing them is like
 * tapping Answer / Decline, which is more reliable than TelecomManager across OEMs.
 */
data class IncomingCall(
    val caller: String,
    val incoming: Boolean = true,
    val answerIntent: PendingIntent? = null,
    val declineIntent: PendingIntent? = null,
)

/**
 * Holds the current incoming/active call fed by [NavBeamNotificationListener].
 * Keeps caller display decoupled from telephony/contacts permissions.
 */
object CallInfoProvider {
    private val _incomingCall = MutableStateFlow<IncomingCall?>(null)
    val incomingCall: StateFlow<IncomingCall?> = _incomingCall.asStateFlow()

    fun update(call: IncomingCall?) { _incomingCall.value = call }
}

/**
 * Answers / rejects the live phone call via TelecomManager so the dash joystick can control calls
 * behind the `ANSWER_PHONE_CALLS` runtime permission. Caller name metadata comes from [CallInfoProvider].
 */
class CallController(private val context: Context) {

    private val tm = context.getSystemService(TelecomManager::class.java)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED

    /** Accept the currently ringing call. No-op if nothing is ringing or permission isn't granted. */
    fun answer(): Boolean {
        if (!hasPermission()) { Log.i(TAG, "answer: no ANSWER_PHONE_CALLS"); return false }
        return runCatching {
            @Suppress("MissingPermission", "DEPRECATION")
            tm?.acceptRingingCall()
            true
        }.onFailure { Log.w(TAG, "answer failed: ${it.message}") }.getOrDefault(false)
    }

    /** End the current call (rejects a ringing one, hangs up an active one). */
    fun hangup(): Boolean {
        if (!hasPermission()) { Log.i(TAG, "hangup: no ANSWER_PHONE_CALLS"); return false }
        return runCatching {
            @Suppress("MissingPermission", "DEPRECATION")
            tm?.endCall() ?: false
        }.onFailure { Log.w(TAG, "hangup failed: ${it.message}") }.getOrDefault(false)
    }

    companion object { private const val TAG = "CallController" }
}
