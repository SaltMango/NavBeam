package io.github.saltmango.navbeam.core

import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AaFitMode
import io.github.saltmango.navbeam.aa.AaFitParams
import io.github.saltmango.navbeam.aa.AaInfoRingConfig
import io.github.saltmango.navbeam.aa.AaRingData
import io.github.saltmango.navbeam.core.map.DashMapStyle
import io.github.saltmango.navbeam.core.map.OsmMapTheme
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.system.google_shared.MapsKeyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class SettingsStoreTest {

    private class FakeKeyStore : SettingsStore.KeyStore {
        val map = linkedMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    @Test
    fun mapProviderMode_parsesPrefAndShortNamesWithDirectionsDefault() {
        assertEquals(MapProviderMode.DIRECTIONS, MapProviderMode.fromPref(null))
        assertEquals(MapProviderMode.DIRECTIONS, MapProviderMode.fromPref(""))
        assertEquals(MapProviderMode.DIRECTIONS, MapProviderMode.fromPref("unknown"))
        assertEquals(MapProviderMode.DIRECTIONS, MapProviderMode.fromPref("directions"))
        assertEquals(MapProviderMode.ROUTES, MapProviderMode.fromPref("ROUTES"))
        assertEquals(MapProviderMode.OSM, MapProviderMode.fromPref("osm"))

        assertEquals(MapProviderMode.DIRECTIONS, MapProviderMode.fromShortName("Directions"))
        assertEquals(MapProviderMode.ROUTES, MapProviderMode.fromShortName("Routes"))
        assertEquals(MapProviderMode.OSM, MapProviderMode.fromShortName("OSM"))
    }

    @Test
    fun mapProviderMode_capabilitiesReflectThreeModes() {
        assertTrue(MapProviderMode.DIRECTIONS.requiresGoogleKey)
        assertTrue(MapProviderMode.DIRECTIONS.isAvailable)

        assertTrue(MapProviderMode.ROUTES.requiresGoogleKey)
        assertTrue(MapProviderMode.ROUTES.isAvailable)

        assertFalse(MapProviderMode.OSM.requiresGoogleKey)
        assertTrue(MapProviderMode.OSM.isAvailable)
    }

    @Test
    fun settingsStore_switchesAllThreeModesAndIsolatesEncryptedKeys() {
        val store = FakeKeyStore()
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val encrypt: (String) -> String = { SecretStore.encryptWithKey(it, aesKey) }
        val decrypt: (String) -> String? = { SecretStore.decryptWithKey(it, aesKey) }

        // Default mode is Directions
        assertEquals(MapProviderMode.DIRECTIONS, SettingsStore.getMapProviderMode(store))

        // Save separate keys for Directions and Routes
        assertTrue(SettingsStore.setApiKey(store, MapProviderMode.DIRECTIONS, "  AIzaSyDirectionsKey1234  ", encrypt))
        assertTrue(SettingsStore.setApiKey(store, MapProviderMode.ROUTES, "AIzaSyRoutesKey5678", encrypt))

        assertEquals(
            "AIzaSyDirectionsKey1234",
            SettingsStore.getApiKey(store, MapProviderMode.DIRECTIONS, decrypt),
        )
        assertEquals(
            "AIzaSyRoutesKey5678",
            SettingsStore.getApiKey(store, MapProviderMode.ROUTES, decrypt),
        )

        // Stored values in underlying prefs must be encrypted, never plaintext
        assertFalse(store.map.values.any { it.contains("AIzaSy") })

        // Switch across all 3 modes without losing stored keys
        SettingsStore.setMapProviderMode(store, MapProviderMode.ROUTES)
        assertEquals(MapProviderMode.ROUTES, SettingsStore.getMapProviderMode(store))
        assertEquals("AIzaSyRoutesKey5678", SettingsStore.getApiKey(store, MapProviderMode.ROUTES, decrypt))

        SettingsStore.setMapProviderMode(store, MapProviderMode.OSM)
        assertEquals(MapProviderMode.OSM, SettingsStore.getMapProviderMode(store))
        assertNull(SettingsStore.apiKeyStorageSlot(MapProviderMode.OSM))
        assertEquals("", SettingsStore.getApiKey(store, MapProviderMode.OSM, decrypt))

        // Attempting to store a key under OSM returns false and is a no-op
        assertFalse(SettingsStore.setApiKey(store, MapProviderMode.OSM, "ignored", encrypt))
        assertEquals("", SettingsStore.getApiKey(store, MapProviderMode.OSM, decrypt))

        // Clearing Directions key leaves Routes key intact
        assertTrue(SettingsStore.setApiKey(store, MapProviderMode.DIRECTIONS, "   ", encrypt))
        assertEquals("", SettingsStore.getApiKey(store, MapProviderMode.DIRECTIONS, decrypt))
        assertEquals("AIzaSyRoutesKey5678", SettingsStore.getApiKey(store, MapProviderMode.ROUTES, decrypt))
    }

    @Test
    fun settingsStore_returnsFalseAndPreservesPreviousValueWhenEncryptionFails() {
        val store = FakeKeyStore()
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val workingEncrypt: (String) -> String = { SecretStore.encryptWithKey(it, aesKey) }
        val workingDecrypt: (String) -> String? = { SecretStore.decryptWithKey(it, aesKey) }

        assertTrue(SettingsStore.setApiKey(store, MapProviderMode.DIRECTIONS, "AIzaSyInitialKey", workingEncrypt))
        assertFalse(SettingsStore.setApiKey(store, MapProviderMode.DIRECTIONS, "AIzaSyBrokenSave") { null })
        assertEquals("AIzaSyInitialKey", SettingsStore.getApiKey(store, MapProviderMode.DIRECTIONS, workingDecrypt))
    }

    @Test
    fun mapsKeyManager_masksKeysWithoutExposingMiddle() {
        assertEquals("", MapsKeyManager.maskKey(""))
        assertEquals("", MapsKeyManager.maskKey("   "))
        assertEquals("Configured", MapsKeyManager.maskKey("shortkey"))
        assertEquals("AIzaSy••••7890", MapsKeyManager.maskKey("AIzaSyExampleSecret7890"))
    }

    @Test
    fun settingsStore_persistsAndReadsRouteOptions() {
        val store = FakeKeyStore()
        assertEquals(RouteOptions(), SettingsStore.getRouteOptions(store))
        assertEquals(RouteTravelMode.TWO_WHEELER, SettingsStore.getRouteOptions(store).travelMode)

        val custom = RouteOptions(
            avoidTolls = true,
            avoidHighways = false,
            avoidFerries = true,
            travelMode = RouteTravelMode.CAR,
        )
        SettingsStore.setRouteOptions(store, custom)
        assertEquals(custom, SettingsStore.getRouteOptions(store))
        assertEquals(RouteTravelMode.CAR, RouteTravelMode.fromPref("CAR"))
        assertEquals(RouteTravelMode.TWO_WHEELER, RouteTravelMode.fromPref("unknown"))
        assertEquals(RouteTravelMode.CAR, RouteTravelMode.fromLabel("Car"))
        assertEquals(RouteTravelMode.TWO_WHEELER, RouteTravelMode.fromLabel("Two-Wheeler"))
    }

    @Test
    fun settingsStore_persistsIndependentAaNavAndAppsFitsAndInfoRing() {
        val store = FakeKeyStore()

        val initial = SettingsStore.loadAaSessionConfig(store)
        assertEquals(AaFitDefaults.DEFAULT_DENSITY, initial.density)
        assertEquals(AaFitDefaults.DEFAULT_NAV_FIT, initial.navFit)
        assertEquals(AaFitDefaults.DEFAULT_APPS_FIT, initial.appsFit)
        assertEquals(AaInfoRingConfig(), initial.infoRing)

        // Unsupported densities fall back to default (160)
        SettingsStore.setAaDensity(store, 120)
        assertEquals(160, SettingsStore.getAaDensity(store))
        SettingsStore.setAaDensity(store, 160)
        assertEquals(160, SettingsStore.getAaDensity(store))
        SettingsStore.setAaDensity(store, 220)
        assertEquals(220, SettingsStore.getAaDensity(store))

        // Nav and Apps fits stay independent, including nullable cropX/Y and clamping
        val customNav = AaFitParams(AaFitMode.CROP, cropPercent = 85, cropX = null, cropY = 40, moveX = 12, moveY = -20)
        val customApps = AaFitParams(AaFitMode.WHOLE_VISIBLE, cropPercent = 55, cropX = -10, cropY = 15, moveX = 999, moveY = -999)
        SettingsStore.setAaNavFit(store, customNav)
        SettingsStore.setAaAppsFit(store, customApps)

        val reloaded = SettingsStore.loadAaSessionConfig(store)
        assertEquals(customNav, reloaded.navFit)
        assertNull(reloaded.navFit.cropX)
        assertEquals(AaFitDefaults.MOVE_RANGE.last, reloaded.appsFit.moveX)
        assertEquals(AaFitDefaults.MOVE_RANGE.first, reloaded.appsFit.moveY)
        assertEquals(-10, reloaded.appsFit.cropX)

        // Info ring config persists and clamps interval / mask
        val ring = AaInfoRingConfig(
            enabled = true,
            showInTitle = false,
            inManeuverPlace = true,
            dataMask = AaRingData.RAIN.bit or AaRingData.GPS.bit,
            carousel = false,
            seconds = 14,
        )
        SettingsStore.setAaInfoRingConfig(store, ring)
        assertEquals(ring, SettingsStore.getAaInfoRingConfig(store))
    }

    @Test
    fun settingsStore_autoCheckUpdatesDefaultsToTrueAndPersistsToggle() {
        val store = FakeKeyStore()
        assertTrue(SettingsStore.getAutoCheckUpdates(store))

        SettingsStore.setAutoCheckUpdates(store, false)
        assertFalse(SettingsStore.getAutoCheckUpdates(store))

        SettingsStore.setAutoCheckUpdates(store, true)
        assertTrue(SettingsStore.getAutoCheckUpdates(store))
    }

    @Test
    fun settingsStore_persistsAndClearsOsmMapTheme() {
        val store = FakeKeyStore()
        assertNull(SettingsStore.getOsmMapTheme(store))
        assertEquals(OsmMapTheme.VOYAGER, OsmMapTheme.resolve(null, DashMapStyle.Day))
        assertEquals(OsmMapTheme.DARK_MATTER, OsmMapTheme.resolve(null, DashMapStyle.Night))

        for (theme in OsmMapTheme.entries) {
            SettingsStore.setOsmMapTheme(store, theme)
            assertEquals(theme, SettingsStore.getOsmMapTheme(store))
            assertEquals(theme, OsmMapTheme.resolve(SettingsStore.getOsmMapTheme(store), DashMapStyle.Day))
            assertEquals(theme, OsmMapTheme.resolve(SettingsStore.getOsmMapTheme(store), DashMapStyle.Night))
        }

        SettingsStore.setOsmMapTheme(store, null)
        assertNull(SettingsStore.getOsmMapTheme(store))
    }
}
