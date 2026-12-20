package io.github.saltmango.navbeam.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Cross-OEM background-execution readiness helpers for screen-off dash streaming.
 */
object DeviceReadiness {
    private const val PREFS = "navbeam_readiness"
    private const val KEY_BATTERY_ASKED = "battery_exemption_asked"
    private const val KEY_BATTERY_MODAL_NEVER_SHOW = "battery_opt_modal_never_show"

    /** True if the OS won't throttle/kill us in the background (needed for screen-off streaming). */
    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    fun batteryExemptionAsked(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BATTERY_ASKED, false)

    fun markBatteryExemptionAsked(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BATTERY_ASKED, true).apply()
    }

    fun isBatteryOptimizationModalNeverShow(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BATTERY_MODAL_NEVER_SHOW, false)

    fun setBatteryOptimizationModalNeverShow(ctx: Context, value: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BATTERY_MODAL_NEVER_SHOW, value).apply()
    }

    fun shouldPromptBatteryExemption(ctx: Context): Boolean {
        if (isIgnoringBatteryOptimizations(ctx)) return false
        if (batteryExemptionAsked(ctx)) return false
        if (isBatteryOptimizationModalNeverShow(ctx)) return false
        val manufacturer = android.os.Build.MANUFACTURER.uppercase()
        val aggressiveOems = listOf("SAMSUNG", "XIAOMI", "ONEPLUS", "OPPO", "REALME", "VIVO")
        return aggressiveOems.any { manufacturer.contains(it) }
    }

    @SuppressLint("BatteryLife")
    fun batteryExemptionIntent(ctx: Context, forActivityResult: Boolean = false): Intent =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${ctx.packageName}"),
        ).apply {
            if (!forActivityResult) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun appSettingsIntent(ctx: Context, forActivityResult: Boolean = false): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${ctx.packageName}"),
        ).apply {
            if (!forActivityResult) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun locationServicesEnabled(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled
    }.getOrDefault(true)
}
