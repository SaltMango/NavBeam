package io.github.saltmango.navbeam.dash.link

import android.net.ConnectivityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashWifiManagerTest {

    @Test
    fun normalizeSsid_stripsQuotesWhitespaceAndUnknownSentinel() {
        assertEquals("RE_AB12_345678", DashWifiManager.normalizeSsid("\"RE_AB12_345678\""))
        assertEquals("DASH_1234", DashWifiManager.normalizeSsid("  \"DASH_1234\"  "))
        assertEquals("", DashWifiManager.normalizeSsid("<unknown ssid>"))
        assertEquals("", DashWifiManager.normalizeSsid("\"<unknown ssid>\""))
        assertEquals("", DashWifiManager.normalizeSsid(null))
        assertEquals("", DashWifiManager.normalizeSsid("   "))
    }

    @Test
    fun decodeWifiSsid_prefersRawUtf8BytesOverQuotedFallback() {
        val rawBytes = "RE_K1G_0099".toByteArray(Charsets.UTF_8)
        assertEquals("RE_K1G_0099", DashWifiManager.decodeWifiSsid(rawBytes, "\"0x5245\""))
        assertEquals("DASH_42", DashWifiManager.decodeWifiSsid(null, "\"DASH_42\""))
        assertEquals("", DashWifiManager.decodeWifiSsid(ByteArray(0), "<unknown ssid>"))
    }

    @Test
    fun matchesSsid_enforcesExactOrPrefixMatchAndRejectsBlanks() {
        assertTrue(DashWifiManager.matchesSsid("RE_AB12_345678", "RE_", prefixMatch = true))
        assertFalse(DashWifiManager.matchesSsid("HOME_WIFI", "RE_", prefixMatch = true))
        assertTrue(DashWifiManager.matchesSsid("RE_AB12_345678", "RE_AB12_345678", prefixMatch = false))
        assertFalse(DashWifiManager.matchesSsid("RE_AB12_999999", "RE_AB12_345678", prefixMatch = false))
        assertFalse(DashWifiManager.matchesSsid("", "RE_", prefixMatch = true))
        assertFalse(DashWifiManager.matchesSsid("RE_AB12_345678", "", prefixMatch = true))
    }

    @Test
    fun callbackLocationFlagMatchesPlatformConstant() {
        assertEquals(
            ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO,
            DashWifiManager.CALLBACK_FLAGS_INCLUDE_LOCATION,
        )
    }
}
