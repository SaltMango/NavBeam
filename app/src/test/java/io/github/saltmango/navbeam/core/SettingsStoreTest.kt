package io.github.saltmango.navbeam.core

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
}
