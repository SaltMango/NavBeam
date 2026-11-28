package io.github.saltmango.navbeam.dash.protocol

import io.github.saltmango.navbeam.dash.link.DashSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class DashAuthTest {

    @Test
    fun dashSocket_trustedControlSenderMatchesExactDashIpOnly() {
        val dash = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
        val sameDash = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
        val otherLan = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 42))
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val unspecified = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))

        assertTrue(DashSocket.isTrustedControlSender(sameDash, dash))
        assertFalse(DashSocket.isTrustedControlSender(otherLan, dash))
        assertFalse(DashSocket.isTrustedControlSender(loopback, dash))
        assertFalse(DashSocket.isTrustedControlSender(unspecified, dash))
        assertFalse(DashSocket.isTrustedControlSender(null, dash))
    }

    @Test
    fun dashAuth_rejectsWeakMalformedAndOversizedRsaKeys() {
        val auth = DashAuth("TEST_BIKE", DashTestProfiles.testProfile())

        val kpg1024 = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pub1024 = kpg1024.generateKeyPair().public as RSAPublicKey
        assertTrue(DashAuth.isValidRsaParameters(pub1024.modulus, pub1024.publicExponent))

        val kpg512 = KeyPairGenerator.getInstance("RSA").apply { initialize(512) }
        val pub512 = kpg512.generateKeyPair().public as RSAPublicKey
        assertFalse(DashAuth.isValidRsaParameters(pub512.modulus, pub512.publicExponent))

        val modEvent = auth.ingest(DashPacket.tlv(0x00, 0x02, pub512.modulus.toByteArray()))
        val expEvent = auth.ingest(DashPacket.tlv(0x00, 0x03, pub512.publicExponent.toByteArray()))
        assertTrue(modEvent is AuthEvent.None)
        assertTrue(expEvent is AuthEvent.None)
        assertNull(auth.sessionKey)

        val evenMod = BigInteger.ONE.shiftLeft(1024)
        assertFalse(DashAuth.isValidRsaParameters(evenMod, BigInteger.valueOf(65537L)))
        assertFalse(DashAuth.isValidRsaParameters(pub1024.modulus, BigInteger.ONE))
        val hugeMod = BigInteger.ONE.shiftLeft(4096).add(BigInteger.ONE)
        assertFalse(DashAuth.isValidRsaParameters(hugeMod, BigInteger.valueOf(65537L)))

        assertTrue(auth.ingest(DashPacket.tlv(0x00, 0x02, pub1024.modulus.toByteArray())) is AuthEvent.None)
        val validSend = auth.ingest(DashPacket.tlv(0x00, 0x03, pub1024.publicExponent.toByteArray()))
        assertTrue(validSend is AuthEvent.SendKey)
        assertEquals(32, auth.sessionKey?.size)
    }

    @Test
    fun dashAuth_confirmRejectAndResetFlow() {
        val auth = DashAuth("TEST_BIKE", DashTestProfiles.testProfile())
        val rejected = auth.ingest(DashPacket.tlv(0x00, 0x04, 0x00))
        assertEquals(AuthEvent.Rejected, rejected)

        auth.reset()
        val confirmed = auth.ingest(DashPacket.tlv(0x00, 0x04, 0x01))
        assertEquals(AuthEvent.Confirmed, confirmed)
    }
}
