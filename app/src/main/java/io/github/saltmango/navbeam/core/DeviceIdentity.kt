package io.github.saltmango.navbeam.core

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Resolves a sanitized local device hostname and hardware model string
 * used to identify the phone on the dash's "Connected to X" screen.
 */
object DeviceIdentity {
    private const val TAG = "DeviceIdentity"

    fun getDeviceLabel(context: Context): String {
        val resolver = context.contentResolver

        val btAdapterName = runCatching {
            val hasBtPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (hasBtPermission) {
                val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                bluetoothManager?.adapter?.name
            } else {
                null
            }
        }.getOrNull()

        val secure = runCatching { Settings.Secure.getString(resolver, "bluetooth_name") }.getOrNull()
        val global = runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        val globalLegacy = runCatching { Settings.Global.getString(resolver, "device_name") }.getOrNull()
        val system = runCatching { Settings.System.getString(resolver, "device_name") }.getOrNull()

        AppLog.d(TAG) {
            "Lookup: btAdapter=$btAdapterName, secure=$secure, global=$global, globalLegacy=$globalLegacy, system=$system"
        }

        val names = listOf(btAdapterName, secure, global, globalLegacy, system)
        for (name in names) {
            if (!name.isNullOrBlank()) {
                val sanitized = name.filter { it.isLetterOrDigit() || it == ' ' }.trim()
                if (sanitized.isNotBlank()) {
                    val result = if (sanitized.length > 12) sanitized.take(12).trim() else sanitized
                    AppLog.i(TAG) { "Selected: '$result' (from raw '$name')" }
                    return result
                }
            }
        }

        val brand = Build.BRAND?.lowercase()?.replaceFirstChar { it.uppercase() } ?: ""
        val model = Build.MODEL ?: "Phone"
        val rawFallback = if (brand.isNotBlank() && !model.contains(brand, ignoreCase = true)) {
            "$brand $model"
        } else {
            model
        }

        val fallback = rawFallback.filter { it.isLetterOrDigit() || it == ' ' }.trim()
        val result = if (fallback.length > 12) fallback.take(12).trim() else fallback
        AppLog.i(TAG) { "Selected Fallback: '$result'" }
        return result.ifBlank { "NavBeam" }
    }
}
