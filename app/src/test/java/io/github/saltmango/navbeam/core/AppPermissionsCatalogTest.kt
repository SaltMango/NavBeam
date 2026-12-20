package io.github.saltmango.navbeam.core

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPermissionsCatalogTest {

    @Test
    fun `non-location specs exclude location across all supported API levels`() {
        listOf(
            Build.VERSION_CODES.Q,
            Build.VERSION_CODES.S,
            Build.VERSION_CODES.TIRAMISU,
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        ).forEach { sdk ->
            val specs = AppPermissionsCatalog.specsForSdk(sdkInt = sdk, includeLocation = false)
            assertFalse(specs.any { it.isLocation || it.id == AppPermissionId.LOCATION })
            assertTrue(specs.none { Manifest.permission.ACCESS_FINE_LOCATION in it.runtimePermissions })
            assertTrue(specs.none { Manifest.permission.ACCESS_COARSE_LOCATION in it.runtimePermissions })
        }
    }

    @Test
    fun `specsForSdk gates API 31 and API 33 permissions properly`() {
        val api29 = AppPermissionsCatalog.specsForSdk(sdkInt = Build.VERSION_CODES.Q, includeLocation = true)
            .map { it.id }
            .toSet()
        assertFalse(AppPermissionId.BLUETOOTH in api29)
        assertFalse(AppPermissionId.NEARBY_WIFI in api29)
        assertFalse(AppPermissionId.NOTIFICATIONS in api29)
        assertTrue(AppPermissionId.LOCATION in api29)
        assertTrue(AppPermissionId.CALLS in api29)
        assertTrue(AppPermissionId.MICROPHONE in api29)
        assertTrue(AppPermissionId.BATTERY_OPTIMIZATION in api29)
        assertTrue(AppPermissionId.NOTIFICATION_ACCESS in api29)
        assertTrue(AppPermissionId.INSTALL_UNKNOWN_APPS in api29)

        val api31 = AppPermissionsCatalog.specsForSdk(sdkInt = Build.VERSION_CODES.S, includeLocation = true)
            .map { it.id }
            .toSet()
        assertTrue(AppPermissionId.BLUETOOTH in api31)
        assertFalse(AppPermissionId.NEARBY_WIFI in api31)
        assertFalse(AppPermissionId.NOTIFICATIONS in api31)

        val api33 = AppPermissionsCatalog.specsForSdk(sdkInt = Build.VERSION_CODES.TIRAMISU, includeLocation = true)
            .map { it.id }
            .toSet()
        assertTrue(AppPermissionId.BLUETOOTH in api33)
        assertTrue(AppPermissionId.NEARBY_WIFI in api33)
        assertTrue(AppPermissionId.NOTIFICATIONS in api33)
    }

    @Test
    fun `resolveStatus differentiates fine, approximate, denied, and special permissions`() {
        val fine = AppPermissionsCatalog.resolveStatus(
            id = AppPermissionId.LOCATION,
            hasRuntimePermission = { it == Manifest.permission.ACCESS_FINE_LOCATION },
            isIgnoringBatteryOptimizations = { false },
            isNotificationAccessGranted = { false },
            canInstallPackages = { false },
        )
        assertEquals(AppPermissionGrantStatus.GRANTED, fine)

        val coarseOnly = AppPermissionsCatalog.resolveStatus(
            id = AppPermissionId.LOCATION,
            hasRuntimePermission = { it == Manifest.permission.ACCESS_COARSE_LOCATION },
            isIgnoringBatteryOptimizations = { false },
            isNotificationAccessGranted = { false },
            canInstallPackages = { false },
        )
        assertEquals(AppPermissionGrantStatus.APPROXIMATE, coarseOnly)

        val denied = AppPermissionsCatalog.resolveStatus(
            id = AppPermissionId.LOCATION,
            hasRuntimePermission = { false },
            isIgnoringBatteryOptimizations = { false },
            isNotificationAccessGranted = { false },
            canInstallPackages = { false },
        )
        assertEquals(AppPermissionGrantStatus.DENIED, denied)

        assertEquals(
            AppPermissionGrantStatus.GRANTED,
            AppPermissionsCatalog.resolveStatus(
                id = AppPermissionId.BATTERY_OPTIMIZATION,
                hasRuntimePermission = { false },
                isIgnoringBatteryOptimizations = { true },
                isNotificationAccessGranted = { false },
                canInstallPackages = { false },
            ),
        )
        assertEquals(
            AppPermissionGrantStatus.GRANTED,
            AppPermissionsCatalog.resolveStatus(
                id = AppPermissionId.NOTIFICATION_ACCESS,
                hasRuntimePermission = { false },
                isIgnoringBatteryOptimizations = { false },
                isNotificationAccessGranted = { true },
                canInstallPackages = { false },
            ),
        )
        assertEquals(
            AppPermissionGrantStatus.GRANTED,
            AppPermissionsCatalog.resolveStatus(
                id = AppPermissionId.INSTALL_UNKNOWN_APPS,
                hasRuntimePermission = { false },
                isIgnoringBatteryOptimizations = { false },
                isNotificationAccessGranted = { false },
                canInstallPackages = { true },
            ),
        )
    }

    @Test
    fun `missingRuntimePermissions collects only denied runtime permissions`() {
        val specs = AppPermissionsCatalog.specsForSdk(sdkInt = Build.VERSION_CODES.TIRAMISU, includeLocation = false)
        val items = specs.map { spec ->
            val status = when (spec.id) {
                AppPermissionId.MICROPHONE -> AppPermissionGrantStatus.GRANTED
                else -> AppPermissionGrantStatus.DENIED
            }
            AppPermissionItem(spec = spec, status = status)
        }

        val missing = AppPermissionsCatalog.missingRuntimePermissions(items)
        assertEquals(
            listOf(
                Manifest.permission.NEARBY_WIFI_DEVICES,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.ANSWER_PHONE_CALLS,
            ),
            missing,
        )
    }
}
