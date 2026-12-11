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
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import io.github.saltmango.navbeam.MainActivity
import io.github.saltmango.navbeam.NavBeamApplication
import io.github.saltmango.navbeam.R
import io.github.saltmango.navbeam.core.AppLog

/**
 * Foreground service keeping NavBeam alive while the phone screen is off during dash projection.
 * Holds a `PARTIAL_WAKE_LOCK` and a high-perf `WifiLock` while the pipeline in `AppContainer`
 * streams video/telemetry, and publishes live navigation progress / Android 16 status-bar chips.
 */
class DashKeepAliveService : Service() {
    companion object {
        private const val TAG = "DashKeepAlive"
        private const val CHANNEL_ID = "navbeam_dash"
        private const val NOTIF_ID = 4701
        const val ACTION_START = "io.github.saltmango.navbeam.DASH_START"
        const val ACTION_STOP = "io.github.saltmango.navbeam.DASH_STOP"
        const val ACTION_USER_DISCONNECT = "io.github.saltmango.navbeam.DASH_USER_DISCONNECT"

        @Volatile private var isForegroundActive = false
        @Volatile private var currentLiveState = DashLiveNotificationState()
        @Volatile private var lastPublishedContent: DashNotificationContent? = null
        @Volatile private var lastPublishedAtMs = 0L

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val i = Intent(appCtx, DashKeepAliveService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) appCtx.startForegroundService(i)
                else appCtx.startService(i)
            }.onFailure { e ->
                AppLog.w(TAG, "Unable to start DashKeepAliveService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            isForegroundActive = false
            lastPublishedContent = null
            lastPublishedAtMs = 0L
            currentLiveState = DashLiveNotificationState()
            runCatching {
                appCtx.stopService(Intent(appCtx, DashKeepAliveService::class.java))
            }
        }

        fun updateLiveState(context: Context, state: DashLiveNotificationState) {
            currentLiveState = state
            if (!isForegroundActive) return
            val nowMs = System.currentTimeMillis()
            val content = DashNotificationFormatter.format(state, nowMs)
            if (!DashNotificationFormatter.shouldPublishUpdate(
                    previous = lastPublishedContent,
                    next = content,
                    nowMs = nowMs,
                    lastPublishedAtMs = lastPublishedAtMs,
                )
            ) {
                return
            }
            val appCtx = context.applicationContext
            val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return
            lastPublishedContent = content
            lastPublishedAtMs = nowMs
            runCatching {
                nm.notify(NOTIF_ID, buildNotification(appCtx, content))
            }
        }

        private fun buildNotification(
            context: Context,
            content: DashNotificationContent,
        ): Notification {
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val stopIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, DashKeepAliveService::class.java).setAction(ACTION_USER_DISCONNECT),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val stopAction = Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_stat_navbeam),
                "Stop",
                stopIntent,
            ).build()

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(context)
            }

            builder
                .setContentTitle(content.title)
                .setContentText(content.text)
                .setSmallIcon(R.drawable.ic_stat_navbeam)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(stopAction)

            content.subText?.let { builder.setSubText(it) }
            if (content.whenMs != null) {
                builder.setWhen(content.whenMs)
                builder.setShowWhen(true)
            } else {
                builder.setShowWhen(false)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
                    builder.setRequestPromotedOngoing(content.requestPromotedOngoing)
                } else {
                    builder.addExtras(
                        Bundle(1).apply {
                            putBoolean("android.requestPromotedOngoing", content.requestPromotedOngoing)
                        }
                    )
                }
                content.shortCriticalText?.let { builder.setShortCriticalText(it) }
                content.progressPermille?.let { permille ->
                    val style = Notification.ProgressStyle()
                        .setProgressIndeterminate(content.indeterminate)
                        .setProgressSegments(
                            listOf(Notification.ProgressStyle.Segment(DashNotificationFormatter.PROGRESS_MAX))
                        )
                    if (!content.indeterminate) {
                        style.setProgress(permille)
                    }
                    builder.setStyle(style)
                }
            } else if (content.progressPermille != null) {
                builder.setProgress(
                    DashNotificationFormatter.PROGRESS_MAX,
                    content.progressPermille,
                    content.indeterminate,
                )
            }

            return builder.build()
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_USER_DISCONNECT -> {
                val coordinator = (applicationContext as? NavBeamApplication)?.container?.dashConnectionCoordinator
                if (coordinator != null) {
                    coordinator.disconnect()
                } else {
                    stopSelf()
                }
                return START_NOT_STICKY
            }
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
        val nowMs = System.currentTimeMillis()
        val initialContent = DashNotificationFormatter.format(currentLiveState, nowMs)
        val notification = buildNotification(this, initialContent)
        // Only claim FOREGROUND_SERVICE_TYPE_LOCATION on API 29+/34+ when location permission is held;
        // otherwise Android 14+ throws SecurityException when starting from route preview before grant.
        // Calling start() again once projection starts upgrades the running service with LOCATION type.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (hasLocationPermission()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                else AppLog.w(TAG, "Location not granted — starting FGS without the LOCATION type")
                startForeground(NOTIF_ID, notification, type)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            isForegroundActive = true
            lastPublishedContent = initialContent
            lastPublishedAtMs = nowMs
            acquireLocks()
            AppLog.i(TAG) { "Foreground service up — wake+wifi locks held" }
        } catch (e: Exception) {
            AppLog.e(TAG, "Foreground service start failed — continuing without locks", e)
            AppLog.nonFatal(e, "DashKeepAliveService.startForegroundLocks")
            isForegroundActive = false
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
        isForegroundActive = false
        lastPublishedContent = null
        lastPublishedAtMs = 0L
        currentLiveState = DashLiveNotificationState()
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
}
