package io.github.saltmango.navbeam.dash.link

import android.os.BatteryManager
import io.github.saltmango.navbeam.dash.profile.HeartbeatItem
import io.github.saltmango.navbeam.dash.profile.TlvSpec
import io.github.saltmango.navbeam.dash.protocol.DashCommands
import io.github.saltmango.navbeam.dash.protocol.DashPacket
import io.github.saltmango.navbeam.dash.protocol.DashTestProfiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneStatusTest {

    @Test
    fun volumeLevel_scalesAndClamps() {
        assertEquals(0, DashCommands.volumeLevel(0, 15))
        assertEquals(5, DashCommands.volumeLevel(8, 15))
        assertEquals(10, DashCommands.volumeLevel(15, 15))
        assertEquals(10, DashCommands.volumeLevel(20, 15))
        assertEquals(DashCommands.LEVEL_UNKNOWN, DashCommands.volumeLevel(5, 0))
        assertEquals(DashCommands.LEVEL_UNKNOWN, DashCommands.volumeLevel(-1, 15))
    }

    @Test
    fun statusOf_handlesInvalidAndValidBatteryValues() {
        assertNull(PhoneStatusReader.statusOf(-1, 100, BatteryManager.BATTERY_STATUS_DISCHARGING, true, 3))
        assertNull(PhoneStatusReader.statusOf(50, 0, BatteryManager.BATTERY_STATUS_DISCHARGING, true, 3))

        val s = PhoneStatusReader.statusOf(
            level = 75,
            scale = 100,
            batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
            gpsOn = false,
            signalLevel = 0,
            musicLevel = 6,
            callLevel = 4,
            bearingDeg = 270,
        )!!
        assertEquals(75, s.batteryPercent)
        assertEquals(true, s.charging)
        assertEquals(false, s.gpsOn)
        assertEquals(false, s.signalPresent)
        assertEquals(6, s.musicLevel)
        assertEquals(4, s.callLevel)
        assertEquals(270, s.bearingDeg)
    }

    @Test
    fun heartbeat_patchesK1gPhoneStatusTlvs() {
        val base = DashTestProfiles.testProfile()
        val profile = base.copy(
            commands = base.commands.copy(
                heartbeat = listOf(
                    HeartbeatItem.Static(TlvSpec(0x06, 0x04, byteArrayOf(0xA2.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x06, 0x0F, byteArrayOf(0xAA.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x06, 0x03, byteArrayOf(0x55.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x06, 0x01, byteArrayOf(0x01.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x05, 0x4C, byteArrayOf(0x13.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x05, 0x1B, byteArrayOf(0x19.toByte()))),
                    HeartbeatItem.Static(TlvSpec(0x05, 0x2D, byteArrayOf(0x00, 0x00))),
                ),
            ),
        )
        val status = DashCommands.PhoneStatus(
            batteryPercent = 82,
            charging = true,
            gpsOn = false,
            signalPresent = false,
            musicLevel = 7,
            callLevel = 3,
            bearingDeg = 300,
        )
        val pkt = DashCommands.heartbeat(profile, status = status)
        val offset = 4 + DashPacket.fixedHeader(profile.protocol).size + 1
        val tlvs = DashPacket.parseIncoming(pkt, offset).associateBy { it.type to it.sub }

        assertArrayEquals(byteArrayOf((82 + 100).toByte()), tlvs.getValue(0x06 to 0x04).value)
        assertArrayEquals(byteArrayOf(0x55.toByte()), tlvs.getValue(0x06 to 0x0F).value)
        assertArrayEquals(byteArrayOf(0xAA.toByte()), tlvs.getValue(0x06 to 0x03).value)
        assertArrayEquals(byteArrayOf(0x00.toByte()), tlvs.getValue(0x06 to 0x01).value)
        assertArrayEquals(byteArrayOf((0x10 + 7).toByte()), tlvs.getValue(0x05 to 0x4C).value)
        assertArrayEquals(byteArrayEqualsSafe(0x10 + 3), tlvs.getValue(0x05 to 0x1B).value)
        assertArrayEquals(byteArrayOf(0x01, 0x2C), tlvs.getValue(0x05 to 0x2D).value)
    }

    @Test
    fun callNotify_encryptsLatin1WithAesCbcAndHeartbeatPreservesCallState() {
        val base = DashTestProfiles.testProfile()
        val profile = base.copy(
            commands = base.commands.copy(
                callNotifyTag = io.github.saltmango.navbeam.dash.profile.TlvTag(0x05, 0x22),
                heartbeat = listOf(
                    HeartbeatItem.Static(TlvSpec(0x05, 0x21, byteArrayOf(0x32))),
                ),
            ),
        )
        val offset = 4 + DashPacket.fixedHeader(profile.protocol).size + 1

        // Heartbeat patches 05:21 to active RINGING (0x0A)
        val hb = DashCommands.heartbeat(profile, callState = DashCommands.CallState.RINGING)
        val hbTlv = DashPacket.parseIncoming(hb, offset).single()
        assertEquals(0x05, hbTlv.type)
        assertEquals(0x21, hbTlv.sub)
        assertArrayEquals(byteArrayOf(0x0A), hbTlv.value)

        // callState & callStateAfter
        val csTlv = DashPacket.parseIncoming(DashCommands.callState(profile, DashCommands.CallState.IN_CALL), offset).single()
        assertEquals(0x05 to 0x21, csTlv.type to csTlv.sub)
        assertArrayEquals(byteArrayOf(0x14), csTlv.value)

        val afterTlv = DashPacket.parseIncoming(DashCommands.callStateAfter(profile), offset).single()
        assertEquals(0x05 to 0x4D, afterTlv.type to afterTlv.sub)
        assertArrayEquals(byteArrayOf(0x32), afterTlv.value)

        // Encrypted 05:22 round-trips to Latin-1 + NUL
        val key = ByteArray(32) { (it + 1).toByte() }
        val iv = ByteArray(16) { (it + 10).toByte() }
        val pkt = DashCommands.callNotify(profile, "Alice Call", sessionKey = key, iv = iv)
        val callTlv = DashPacket.parseIncoming(pkt, offset).single()
        assertEquals(0x05 to 0x22, callTlv.type to callTlv.sub)
        assertArrayEquals(iv, callTlv.value.copyOfRange(0, 16))
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.IvParameterSpec(iv),
        )
        val decrypted = cipher.doFinal(callTlv.value.copyOfRange(16, callTlv.value.size))
        assertArrayEquals("Alice Call\u0000".toByteArray(Charsets.ISO_8859_1), decrypted)
    }

    private fun byteArrayEqualsSafe(v: Int): ByteArray = byteArrayOf(v.toByte())
}
