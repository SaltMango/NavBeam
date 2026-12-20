package io.github.saltmango.navbeam.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.saltmango.navbeam.media.MediaInfoProvider
import io.github.saltmango.navbeam.update.AndroidApkInstaller

enum class AppPermissionId {
    LOCATION,
    NEARBY_WIFI,
    BLUETOOTH,
    NOTIFICATIONS,
    CALLS,
    MICROPHONE,
    BATTERY_OPTIMIZATION,
    NOTIFICATION_ACCESS,
    INSTALL_UNKNOWN_APPS,
}

enum class AppPermissionGrantStatus {
    GRANTED,
    APPROXIMATE,
    DENIED,
}

sealed interface AppPermissionAction {
    data class Runtime(val permissions: List<String>) : AppPermissionAction
    data class SpecialSettings(
        val primaryIntent: Intent,
        val fallbackIntent: Intent? = null,
    ) : AppPermissionAction
}

data class AppPermissionSpec(
    val id: AppPermissionId,
    val title: String,
    val description: String,
    val isLocation: Boolean,
    val runtimePermissions: List<String>,
)

data class AppPermissionItem(
    val spec: AppPermissionSpec,
    val status: AppPermissionGrantStatus,
) {
    val isGranted: Boolean
        get() = status == AppPermissionGrantStatus.GRANTED || status == AppPermissionGrantStatus.APPROXIMATE
}

/**
 * Central catalog of user-grantable permissions declared in AndroidManifest.xml, supporting both
 * the Home first-launch non-location prompt and the full Settings permissions manager.
 */
object AppPermissionsCatalog {

    // Parameterized `sdkInt` (defaulting to Build.VERSION.SDK_INT) keeps API-level gating testable on JVM.
    @SuppressLint("InlinedApi")
    fun specsForSdk(
        sdkInt: Int = Build.VERSION.SDK_INT,
        includeLocation: Boolean,
    ): List<AppPermissionSpec> = buildList {
        if (includeLocation) {
            add(
                AppPermissionSpec(
                    id = AppPermissionId.LOCATION,
                    title = "Location (GPS)",
                    description = "Turn-by-turn GPS navigation, speed, and dash Wi-Fi discovery",
                    isLocation = true,
                    runtimePermissions = listOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                ),
            )
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            add(
                AppPermissionSpec(
                    id = AppPermissionId.NEARBY_WIFI,
                    title = "Nearby Wi-Fi devices",
                    description = "Discover and link your motorcycle dash over Wi-Fi",
                    isLocation = false,
                    runtimePermissions = listOf(Manifest.permission.NEARBY_WIFI_DEVICES),
                ),
            )
        }
        if (sdkInt >= Build.VERSION_CODES.S) {
            add(
                AppPermissionSpec(
                    id = AppPermissionId.BLUETOOTH,
                    title = "Nearby devices (Bluetooth)",
                    description = "Read dash Bluetooth status and audio handshake",
                    isLocation = false,
                    runtimePermissions = listOf(Manifest.permission.BLUETOOTH_CONNECT),
                ),
            )
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            add(
                AppPermissionSpec(
                    id = AppPermissionId.NOTIFICATIONS,
                    title = "Notifications",
                    description = "Show live ride progress and dash connection status",
                    isLocation = false,
                    runtimePermissions = listOf(Manifest.permission.POST_NOTIFICATIONS),
                ),
            )
        }
        add(
            AppPermissionSpec(
                id = AppPermissionId.CALLS,
                title = "Phone calls",
                description = "Answer or reject incoming calls from the dash joystick",
                isLocation = false,
                runtimePermissions = listOf(Manifest.permission.ANSWER_PHONE_CALLS),
            ),
        )
        add(
            AppPermissionSpec(
                id = AppPermissionId.MICROPHONE,
                title = "Microphone",
                description = "Forward voice commands to Gemini / Android Auto",
                isLocation = false,
                runtimePermissions = listOf(Manifest.permission.RECORD_AUDIO),
            ),
        )
        add(
            AppPermissionSpec(
                id = AppPermissionId.BATTERY_OPTIMIZATION,
                title = "Background running",
                description = "Keep dash streaming active when your phone screen is off",
                isLocation = false,
                runtimePermissions = emptyList(),
            ),
        )
        add(
            AppPermissionSpec(
                id = AppPermissionId.NOTIFICATION_ACCESS,
                title = "Notification access",
                description = "Display now-playing media and caller info on the dash",
                isLocation = false,
                runtimePermissions = emptyList(),
            ),
        )
        add(
            AppPermissionSpec(
                id = AppPermissionId.INSTALL_UNKNOWN_APPS,
                title = "Install unknown apps",
                description = "Install NavBeam updates downloaded from GitHub Releases",
                isLocation = false,
                runtimePermissions = emptyList(),
            ),
        )
    }

    fun missingRuntimePermissions(items: List<AppPermissionItem>): List<String> =
        items
            .filter { it.status == AppPermissionGrantStatus.DENIED && it.spec.runtimePermissions.isNotEmpty() }
            .flatMap { it.spec.runtimePermissions }
            .distinct()

    fun resolveStatus(
        id: AppPermissionId,
        hasRuntimePermission: (String) -> Boolean,
        isIgnoringBatteryOptimizations: () -> Boolean,
        isNotificationAccessGranted: () -> Boolean,
        canInstallPackages: () -> Boolean,
    ): AppPermissionGrantStatus = when (id) {
        AppPermissionId.LOCATION -> when {
            hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION) -> AppPermissionGrantStatus.GRANTED
            hasRuntimePermission(Manifest.permission.ACCESS_COARSE_LOCATION) -> AppPermissionGrantStatus.APPROXIMATE
            else -> AppPermissionGrantStatus.DENIED
        }
        AppPermissionId.NEARBY_WIFI ->
            if (hasRuntimePermission(Manifest.permission.NEARBY_WIFI_DEVICES)) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.BLUETOOTH ->
            if (hasRuntimePermission(Manifest.permission.BLUETOOTH_CONNECT)) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.NOTIFICATIONS ->
            if (hasRuntimePermission(Manifest.permission.POST_NOTIFICATIONS)) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.CALLS ->
            if (hasRuntimePermission(Manifest.permission.ANSWER_PHONE_CALLS)) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.MICROPHONE ->
            if (hasRuntimePermission(Manifest.permission.RECORD_AUDIO)) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.BATTERY_OPTIMIZATION ->
            if (isIgnoringBatteryOptimizations()) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.NOTIFICATION_ACCESS ->
            if (isNotificationAccessGranted()) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
        AppPermissionId.INSTALL_UNKNOWN_APPS ->
            if (canInstallPackages()) AppPermissionGrantStatus.GRANTED
            else AppPermissionGrantStatus.DENIED
    }

    fun snapshot(
        context: Context,
        includeLocation: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<AppPermissionItem> {
        val appCtx = context.applicationContext
        val apkInstaller = AndroidApkInstaller(appCtx)
        return specsForSdk(sdkInt = sdkInt, includeLocation = includeLocation).map { spec ->
            val status = resolveStatus(
                id = spec.id,
                hasRuntimePermission = { perm ->
                    ContextCompat.checkSelfPermission(appCtx, perm) == PackageManager.PERMISSION_GRANTED
                },
                isIgnoringBatteryOptimizations = { DeviceReadiness.isIgnoringBatteryOptimizations(appCtx) },
                isNotificationAccessGranted = { MediaInfoProvider.isAccessGranted(appCtx) },
                canInstallPackages = { apkInstaller.canInstallPackages() },
            )
            AppPermissionItem(spec = spec, status = status)
        }
    }

    fun actionFor(context: Context, spec: AppPermissionSpec): AppPermissionAction {
        if (spec.runtimePermissions.isNotEmpty()) {
            return AppPermissionAction.Runtime(spec.runtimePermissions)
        }
        val appCtx = context.applicationContext
        val apkInstaller = AndroidApkInstaller(appCtx)
        return when (spec.id) {
            AppPermissionId.BATTERY_OPTIMIZATION -> AppPermissionAction.SpecialSettings(
                primaryIntent = DeviceReadiness.batteryExemptionIntent(appCtx, forActivityResult = true),
                fallbackIntent = DeviceReadiness.appSettingsIntent(appCtx, forActivityResult = true),
            )
            AppPermissionId.NOTIFICATION_ACCESS -> AppPermissionAction.SpecialSettings(
                primaryIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                fallbackIntent = DeviceReadiness.appSettingsIntent(appCtx, forActivityResult = true),
            )
            AppPermissionId.INSTALL_UNKNOWN_APPS -> AppPermissionAction.SpecialSettings(
                primaryIntent = apkInstaller.installPermissionSettingsIntent(forActivityResult = true),
                fallbackIntent = apkInstaller.fallbackInstallPermissionSettingsIntent(forActivityResult = true),
            )
            else -> AppPermissionAction.SpecialSettings(
                primaryIntent = DeviceReadiness.appSettingsIntent(appCtx, forActivityResult = true),
            )
        }
    }
}
