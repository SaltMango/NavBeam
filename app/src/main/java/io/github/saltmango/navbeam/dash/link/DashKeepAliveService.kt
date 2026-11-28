package io.github.saltmango.navbeam.dash.link

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import io.github.saltmango.navbeam.MainActivity
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.core.AppLog

/**
 * Foreground service keeping NavBeam alive while the phone screen is off during dash projection.
 * Holds a `PARTIAL_WAKE_LOCK` and a high-perf `WifiLock` while the pipeline in `AppContainer`
 * streams video/telemetry; stops non-sticky so orphan locks never survive process termination.
 */
class DashKeepAliveService : Service() {
    companion object {
        private const val TAG = "DashKeepAlive"
        private const val CHANNEL_ID = "navbeam_dash"
        private const val NOTIF_ID = 4701
        const val ACTION_START = "io.github.saltmango.navbeam.DASH_START"
        const val ACTION_STOP = "io.github.saltmango.navbeam.DASH_STOP"

        fun start(context: Context) {
            val i = Intent(context, DashKeepAliveService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, DashKeepAliveService::class.java).setAction(ACTION_STOP)
            )
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            else -> startForegroundLocks()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundLocks() {
        createChannel()
        // Only claim FOREGROUND_SERVICE_TYPE_LOCATION on API 29+/34+ when location permission is held;
        // otherwise Android 14+ throws SecurityException when starting from route preview before grant.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (hasLocationPermission()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                else AppLog.w(TAG, "Location not granted — starting FGS without the LOCATION type")
                startForeground(NOTIF_ID, buildNotification(), type)
            } else {
                startForeground(NOTIF_ID, buildNotification())
            }
            acquireLocks()
            AppLog.i(TAG) { "Foreground service up — wake+wifi locks held" }
        } catch (e: Exception) {
            AppLog.e(TAG, "Foreground service start failed — continuing without locks", e)
            AppLog.nonFatal(e, "DashKeepAliveService.startForegroundLocks")
            stopSelf()
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "navbeam:dash").apply {
                setReferenceCounted(false)
            }
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire()
        }

        @Suppress("DEPRECATION")
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "navbeam:dash").apply {
                setReferenceCounted(false)
            }
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    override fun onDestroy() {
        releaseLocks()
        AppLog.i(TAG) { "Foreground service stopped — locks released" }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Dash streaming",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = "Keeps the map streaming to the dash" }
            )
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }

        return builder
            .setContentTitle("NavBeam — streaming to dash")
            .setContentText("Map is live on the dash. Screen can stay off.")
            .setSmallIcon(R.drawable.ic_stat_navbeam)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }
}
