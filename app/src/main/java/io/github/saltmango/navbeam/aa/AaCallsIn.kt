package io.github.saltmango.navbeam.aa

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Call-in trigger for Android Auto 17.3 and older, where Android Auto dials the head unit instead of
 * opening a TCP head unit server. Android Auto is asked, with no developer switch required, to
 * project to `127.0.0.1:5288` where the receiver listens.
 */
internal object AaCallsIn {
    const val PORT = 5288

    private const val RECEIVER = "com.google.android.apps.auto.wireless.setup.receiver.WirelessStartupReceiver"
    private const val ACTION = "com.google.android.apps.auto.wireless.setup.receiver.wirelessstartup.START"
    private const val FRONT_MS = 1_200L
    private const val LOOPBACK = "127.0.0.1"

    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun poke(context: Context, port: Int = PORT, log: (String) -> Unit) {
        val app = context.applicationContext
        try {
            app.startActivity(AndroidAuto.settingsIntent())
        } catch (e: SecurityException) {
            log("AaCallsIn: Android Auto screen could not be brought forward (${e.message})")
        } catch (e: ActivityNotFoundException) {
            log("AaCallsIn: Android Auto has no settings screen to bring forward (${e.message})")
        }
        main.postDelayed({ ask(app, port, log) }, FRONT_MS)
    }

    private fun ask(app: Context, port: Int, log: (String) -> Unit) {
        val intent = Intent(ACTION)
            .setClassName(AndroidAuto.PACKAGE, RECEIVER)
            .putExtra("ip_address", LOOPBACK)
            .putExtra("projection_port", port)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        try {
            app.sendBroadcast(intent)
            log("AaCallsIn: asked Android Auto to dial $LOOPBACK:$port")
        } catch (e: SecurityException) {
            log("AaCallsIn: broadcast refused (${e.message})")
        }
    }
}
