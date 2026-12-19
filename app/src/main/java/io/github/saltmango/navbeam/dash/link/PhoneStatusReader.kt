package io.github.saltmango.navbeam.dash.link

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.media.AudioManager
import android.os.BatteryManager
import android.telephony.TelephonyManager
import io.github.saltmango.navbeam.dash.protocol.DashCommands

/**
 * Reads live phone state for the dash's 1 Hz heartbeat: battery percentage, charging state,
 * GPS provider enabled flag, cellular signal presence, and music/call volume levels (0..10).
 *
 * Uses only cheap system reads and the sticky battery broadcast (no background receiver,
 * no location permission required, no polling of cell info lists).
 */
class PhoneStatusReader(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)

    /** Current phone status, or `null` when battery state cannot be read. */
    fun read(): DashCommands.PhoneStatus? = runCatching {
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val gps = runCatching {
            app.getSystemService(LocationManager::class.java)?.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrNull()
        val signal = runCatching {
            app.getSystemService(TelephonyManager::class.java)?.signalStrength?.level
        }.getOrNull()
        statusOf(
            level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            batteryStatus = battery.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
            gpsOn = gps,
            signalLevel = signal,
            musicLevel = readVolumeLevel(AudioManager.STREAM_MUSIC),
            callLevel = readVolumeLevel(AudioManager.STREAM_VOICE_CALL),
        )
    }.getOrNull()

    private fun readVolumeLevel(stream: Int): Int = runCatching {
        audio?.let { DashCommands.volumeLevel(it.getStreamVolume(stream), it.getStreamMaxVolume(stream)) }
    }.getOrNull() ?: DashCommands.LEVEL_UNKNOWN

    companion object {
        private const val PERCENT = 100

        fun statusOf(
            level: Int,
            scale: Int,
            batteryStatus: Int,
            gpsOn: Boolean?,
            signalLevel: Int?,
            musicLevel: Int = DashCommands.LEVEL_UNKNOWN,
            callLevel: Int = DashCommands.LEVEL_UNKNOWN,
            bearingDeg: Int = DashCommands.BEARING_NONE,
        ): DashCommands.PhoneStatus? {
            if (level < 0 || scale <= 0) return null
            return DashCommands.PhoneStatus(
                batteryPercent = (level * PERCENT / scale).coerceIn(0, PERCENT),
                charging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
                    batteryStatus == BatteryManager.BATTERY_STATUS_FULL,
                gpsOn = gpsOn ?: true,
                signalPresent = signalLevel?.let { it > 0 } ?: true,
                musicLevel = musicLevel,
                callLevel = callLevel,
                bearingDeg = bearingDeg,
            )
        }
    }
}
