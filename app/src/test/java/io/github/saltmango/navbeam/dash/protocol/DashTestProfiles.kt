package io.github.saltmango.navbeam.dash.protocol

import io.github.saltmango.navbeam.dash.profile.BurstItem
import io.github.saltmango.navbeam.dash.profile.CommandProtocolConfig
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DisplayConfig
import io.github.saltmango.navbeam.dash.profile.DisplayShape
import io.github.saltmango.navbeam.dash.profile.HeartbeatItem
import io.github.saltmango.navbeam.dash.profile.NavTagsConfig
import io.github.saltmango.navbeam.dash.profile.NetworkConfig
import io.github.saltmango.navbeam.dash.profile.ProtocolConfig
import io.github.saltmango.navbeam.dash.profile.TlvSpec
import io.github.saltmango.navbeam.dash.profile.TlvTag

internal object DashTestProfiles {
    fun testProfile(): DashProfile = DashProfile(
        id = "proto_test",
        name = "Protocol Test Profile",
        version = 1,
        network = NetworkConfig(
            defaultSsidPrefix = "TEST_",
            defaultPassword = "password123",
            gatewayIp = "10.0.0.1",
            controlTxPort = 3000,
            controlRxPort = 3002,
            videoRtpPort = 6000,
        ),
        display = DisplayConfig(
            width = 640,
            height = 480,
            shape = DisplayShape.RECTANGLE,
            frameDurationActiveMs = 250L,
            frameDurationIdleMs = 500L,
            motionHoldMs = 1500L,
            activeBitrateBps = 200_000,
            idleBitrateBps = 100_000,
            h264Level = "4.1",
            prependSpsPpsToIdr = true,
            forceSpsBaseline = true,
            dropSeiAndAud = true,
            rtpMaxPayloadBytes = 1380,
            rtpPayloadType = 96,
        ),
        protocol = ProtocolConfig(
            magic = "TEST",
            fixedHeaderHex = "0102030405060708",
            incomingHeaderOffset = 8,
            authType = "RSA_AES_256",
            projKeepAliveMs = 250L,
            routeCardKeepAliveMs = 1000L,
            authTimeoutMs = 15000L,
            maxAuthAttempts = 4,
            burstPauseMs = 20L,
            rxWatchdogMs = 6000L,
            rsaCiphertextBytes = 128,
            maxRouteTitleBytes = 60,
            maxMediaFieldChars = 20,
        ),
        commands = CommandProtocolConfig(
            authRequest = TlvSpec(0x00, 0x00, byteArrayOf(0x01)),
            authSendKeyTag = TlvTag(0x00, 0x01),
            authModulusTag = TlvTag(0x00, 0x02),
            authExponentTag = TlvTag(0x00, 0x03),
            authStatusTag = TlvTag(0x00, 0x04),
            authConfirmByte = 0x01,
            hostnameTag = TlvTag(0x00, 0x05),
            timeSyncTag = TlvTag(0x00, 0x06),
            initialBurst = listOf(
                listOf(BurstItem.AuthRequest, BurstItem.Hostname),
                listOf(BurstItem.Static(TlvSpec(0x00, 0x09, byteArrayOf(0x7F))))
            ),
            heartbeat = listOf(
                HeartbeatItem.Temperature,
                HeartbeatItem.Static(TlvSpec(0x00, 0x07, byteArrayOf(0x42)))
            ),
            heartbeatTempTag = TlvTag(0x00, 0x08),
            heartbeatTempOffset = 10,
            heartbeatDefaultTempC = 25,
            navContext = listOf(TlvSpec(0x01, 0x00, byteArrayOf(0x01))),
            emptyLists = emptyList(),
            navStart = listOf(TlvSpec(0x01, 0x01, byteArrayOf(0x01))),
            navPlaceholder = emptyList(),
            projectionFrame = listOf(TlvSpec(0x01, 0x02, byteArrayOf(0x01))),
            projectionOn = listOf(TlvSpec(0x01, 0x03, byteArrayOf(0x01))),
            projectionStop = listOf(TlvSpec(0x01, 0x02, byteArrayOf(0x00))),
            projectionOff = listOf(TlvSpec(0x01, 0x03, byteArrayOf(0x00))),
            frameDecodedIdrNotify = TlvSpec(0x02, 0x01, byteArrayOf(0x01)),
            frameDecodedIdrAck = listOf(TlvSpec(0x02, 0x02, byteArrayOf(0x01))),
            frameDecodedPNotify = TlvSpec(0x02, 0x03, byteArrayOf(0x01)),
            frameDecodedPAck = listOf(TlvSpec(0x02, 0x04, byteArrayOf(0x01))),
            buttonEventTag = TlvTag(0x03, 0x01),
            buttonAckTag = TlvTag(0x03, 0x02),
            telemetryEncryptedType = 0x0F,
            telemetryPlainType = 0x0C,
            nowPlayingTag = TlvTag(0x04, 0x01),
            callNotifyTag = TlvTag(0x04, 0x02),
            albumArtTag = TlvTag(0x04, 0x03),
            navTags = NavTagsConfig(
                titleTag = TlvTag(0x10, 0x01),
                primaryManeuverTag = TlvTag(0x10, 0x02),
                secondaryManeuverTag = TlvTag(0x10, 0x03),
                primaryDistTag = TlvTag(0x10, 0x04),
                secondaryDistTag = TlvTag(0x10, 0x05),
                primaryUnitTag = TlvTag(0x10, 0x06),
                secondaryUnitTag = TlvTag(0x10, 0x07),
                etaTag = TlvTag(0x10, 0x08),
                totalDistTag = TlvTag(0x10, 0x09),
                totalUnitTag = TlvTag(0x10, 0x0A),
                unitMetersByte = 0x01,
                unitKmTenthsByte = 0x02,
                projectionFlagTag = TlvTag(0x10, 0x0B),
                projectionFlagOnByte = 0x01,
                projectionFlagOffByte = 0x00,
            ),
        ),
        maneuvers = mapOf(
            "DESTINATION" to 0x00,
            "STRAIGHT" to 0x10,
            "TURN_LEFT" to 0x11,
            "TURN_RIGHT" to 0x12,
            "UTURN" to 0x13,
            "DEPART" to 0x14,
            "BLANK" to 0x15,
            "UNKNOWN" to 0x16,
            "ROUNDABOUT_1" to 0x21,
            "ROUNDABOUT_2" to 0x22,
            "ROUNDABOUT_CCW" to 0x30,
            "ROUNDABOUT_CCW_3" to 0x33,
        ),
    )
}
