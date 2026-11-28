package io.github.saltmango.navbeam.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {

    @Test
    fun redact_stripsCoordinatesAndSsids() {
        val raw = "connect fail at 12.971604, 77.594566 and -33.8688,151.2093 with ssid='MY_PRIVATE_BIKE' or SSID=DASH_42"
        val clean = LogRedactor.redact(raw)

        assertFalse(clean.contains("12.971604"))
        assertFalse(clean.contains("77.594566"))
        assertFalse(clean.contains("-33.8688"))
        assertFalse(clean.contains("MY_PRIVATE_BIKE"))
        assertFalse(clean.contains("DASH_42"))
        assertTrue(clean.contains("[redacted-coord]"))
        assertTrue(clean.contains("ssid=[redacted]"))
    }

    @Test
    fun redact_stripsPasswordsAndApiKeys() {
        val raw = "https://maps.googleapis.com/maps/api/directions/json?origin=1,2&key=AIzaSyA1234567890abcdefGHIJK&token=secret99 password='bikePass!' password=rawpass"
        val clean = LogRedactor.redact(raw)

        assertFalse(clean.contains("AIzaSy"))
        assertFalse(clean.contains("secret99"))
        assertFalse(clean.contains("bikePass!"))
        assertFalse(clean.contains("rawpass"))
        assertTrue(clean.contains("password=[redacted]"))
    }
}
