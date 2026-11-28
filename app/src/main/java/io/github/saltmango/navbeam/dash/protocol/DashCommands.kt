package io.github.saltmango.navbeam.dash.protocol

import io.github.saltmango.navbeam.dash.profile.BurstItem
import io.github.saltmango.navbeam.dash.profile.CommandProtocolConfig
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.HeartbeatItem
import io.github.saltmango.navbeam.dash.profile.ProtocolConfig
import java.io.ByteArrayOutputStream
import java.util.Calendar

/**
 * Pure-Kotlin control-plane command builders driven exclusively by the passed
 * [DashProfile] / [ProtocolConfig] / [CommandProtocolConfig].
 */
object DashCommands {

    fun maneuverCode(profile: DashProfile, key: String, fallback: Int = 0): Int =
        profile.maneuvers[key] ?: fallback

    fun unitMeters(profile: DashProfile): Int = profile.commands.navTags.unitMetersByte
    fun unitKmTenths(profile: DashProfile): Int = profile.commands.navTags.unitKmTenthsByte

    // ── Auth ──────────────────────────────────────────────────────────────
    fun authRequest(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.authRequest))

    fun authSendKey(profile: DashProfile, ciphertext: ByteArray): ByteArray =
        authSendKey(profile.commands, profile.protocol, ciphertext)

    fun authSendKey(
        cmd: CommandProtocolConfig,
        proto: ProtocolConfig,
        ciphertext: ByteArray,
    ): ByteArray {
        val expected = proto.rsaCiphertextBytes
        require(expected <= 0 || ciphertext.size == expected) {
            "authSendKey expects ${expected}B ciphertext, got ${ciphertext.size}"
        }
        return DashPacket.build(proto, DashPacket.tlv(cmd.authSendKeyTag, ciphertext))
    }

    // ── Initial burst ─────────────────────────────────────────────────────
    fun initialBurst(profile: DashProfile, hostname: String = "NavBeam"): List<ByteArray> =
        profile.commands.initialBurst.map { pktSpec ->
            val tlvs = pktSpec.map { item ->
                when (item) {
                    BurstItem.AuthRequest -> DashPacket.tlv(profile.commands.authRequest)
                    BurstItem.Hostname -> hostnameTlv(profile.commands, hostname)
                    BurstItem.TimeSync -> timeSyncTlv(profile.commands)
                    is BurstItem.Static -> DashPacket.tlv(item.tlv)
                }
            }.toTypedArray()
            DashPacket.build(profile.protocol, *tlvs)
        }

    fun timeSync(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, timeSyncTlv(profile.commands))

    private fun timeSyncTlv(cmd: CommandProtocolConfig): Tlv {
        val cal = Calendar.getInstance()
        return DashPacket.tlv(
            cmd.timeSyncTag,
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            cal.get(Calendar.SECOND),
        )
    }

    fun hostnameAnnounce(profile: DashProfile, hostname: String = "NavBeam"): ByteArray =
        DashPacket.build(profile.protocol, hostnameTlv(profile.commands, hostname))

    private fun hostnameTlv(cmd: CommandProtocolConfig, hostname: String): Tlv {
        val raw = hostname.toByteArray(Charsets.UTF_8).let {
            if (it.size > 200) it.copyOf(200) else it
        }
        return DashPacket.tlv(cmd.hostnameTag, raw + 0x00.toByte())
    }

    // ── Navigation mode & projection control ──────────────────────────────
    fun navContext(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.navContext.map { DashPacket.tlv(it) }.toTypedArray())

    fun emptyLists(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.emptyLists.map { DashPacket.tlv(it) }.toTypedArray())

    fun navStart(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.navStart.map { DashPacket.tlv(it) }.toTypedArray())

    fun navPlaceholder(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.navPlaceholder.map { DashPacket.tlv(it) }.toTypedArray())

    fun projectionFrame(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.projectionFrame.map { DashPacket.tlv(it) }.toTypedArray())

    fun projectionOn(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.projectionOn.map { DashPacket.tlv(it) }.toTypedArray())

    fun projectionStop(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.projectionStop.map { DashPacket.tlv(it) }.toTypedArray())

    fun projectionOff(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.projectionOff.map { DashPacket.tlv(it) }.toTypedArray())

    // ── Frame-decoded acknowledgements & button acks ──────────────────────
    fun frameDecodedIdr(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.frameDecodedIdrAck.map { DashPacket.tlv(it) }.toTypedArray())

    fun frameDecodedP(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, *profile.commands.frameDecodedPAck.map { DashPacket.tlv(it) }.toTypedArray())

    fun buttonAck(profile: DashProfile, code: Byte): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.buttonAckTag, code.toInt() and 0xFF))

    // ── Status heartbeat ──────────────────────────────────────────────────
    fun heartbeat(
        profile: DashProfile,
        tempC: Int = profile.commands.heartbeatDefaultTempC,
    ): ByteArray {
        val cmd = profile.commands
        val tlvs = cmd.heartbeat.map { item ->
            when (item) {
                HeartbeatItem.Temperature -> DashPacket.tlv(
                    cmd.heartbeatTempTag,
                    (tempC + cmd.heartbeatTempOffset) and 0xFF
                )
                is HeartbeatItem.Static -> DashPacket.tlv(item.tlv)
            }
        }.toTypedArray()
        return DashPacket.build(profile.protocol, *tlvs)
    }

    // ── Route card & live navigation info ─────────────────────────────────
    fun routeCard(
        profile: DashProfile,
        title: String,
        projectionOn: Boolean = false,
        maneuver: Int? = null,
        secondaryManeuver: Int? = null,
        secondaryDist: Int? = null,
        secondaryUnit: Int? = null,
        primaryDist: Int? = null,
        primaryUnit: Int? = null,
        totalDist: Int? = null,
        totalUnit: Int? = null,
        etaHHMM: String? = null,
    ): ByteArray {
        val proto = profile.protocol
        val nav = profile.commands.navTags
        val maxTitle = proto.maxRouteTitleBytes.coerceAtLeast(1)
        val rt = title.toByteArray(Charsets.UTF_8).let {
            if (it.size > maxTitle) it.copyOf(maxTitle) else it
        } + 0x00.toByte()

        val primManeuver = maneuver ?: maneuverCode(profile, "DEPART")
        val secManeuver = secondaryManeuver ?: maneuverCode(profile, "BLANK")
        val secDist = secondaryDist ?: 0
        val tDist = totalDist ?: 0
        val pUnit = primaryUnit ?: nav.unitMetersByte
        val sUnit = secondaryUnit ?: nav.unitMetersByte
        val tUnit = totalUnit ?: nav.unitKmTenthsByte
        val etaBytes = if (etaHHMM != null && etaHHMM.length == 4) {
            etaHHMM.toByteArray(Charsets.US_ASCII)
        } else {
            "0000".toByteArray(Charsets.US_ASCII)
        }

        val tlvs = mutableListOf(
            DashPacket.tlv(nav.titleTag, rt),
            DashPacket.tlv(nav.primaryManeuverTag, primManeuver and 0xFF),
            DashPacket.tlv(nav.secondaryManeuverTag, secManeuver and 0xFF),
        )
        if (primaryDist != null) {
            tlvs += DashPacket.tlv(nav.primaryDistTag, (primaryDist shr 8) and 0xFF, primaryDist and 0xFF)
        }
        tlvs += listOf(
            DashPacket.tlv(nav.secondaryDistTag, (secDist shr 8) and 0xFF, secDist and 0xFF),
            DashPacket.tlv(nav.primaryUnitTag, pUnit and 0xFF),
            DashPacket.tlv(nav.secondaryUnitTag, sUnit and 0xFF),
            DashPacket.tlv(nav.etaTag, etaBytes),
            DashPacket.tlv(nav.totalDistTag, (tDist shr 8) and 0xFF, tDist and 0xFF),
            DashPacket.tlv(nav.totalUnitTag, tUnit and 0xFF),
            DashPacket.tlv(
                nav.projectionFlagTag,
                (if (projectionOn) nav.projectionFlagOnByte else nav.projectionFlagOffByte) and 0xFF
            ),
        )
        nav.routeCardExtraTlvs.forEach { tlvs += DashPacket.tlv(it) }
        return DashPacket.build(proto, *tlvs.toTypedArray())
    }

    fun activeNavPacket(
        profile: DashProfile,
        maneuver: Int = maneuverCode(profile, "STRAIGHT"),
        primaryDist: Int = 0,
        primaryUnit: Int = profile.commands.navTags.unitMetersByte,
        totalDist: Int = 0,
        totalUnit: Int = profile.commands.navTags.unitMetersByte,
        secondaryManeuver: Int = maneuverCode(profile, "BLANK"),
        secondaryDist: Int = 0,
        secondaryUnit: Int = profile.commands.navTags.unitMetersByte,
        projectionOn: Boolean = true,
        roadName: String? = null,
    ): ByteArray {
        val proto = profile.protocol
        val nav = profile.commands.navTags
        val maxTitle = proto.maxRouteTitleBytes.coerceAtLeast(1)
        val tlvs = mutableListOf<Tlv>()
        if (roadName != null) {
            val rt = roadName.toByteArray(Charsets.UTF_8).let {
                if (it.size > maxTitle) it.copyOf(maxTitle) else it
            } + 0x00.toByte()
            tlvs += DashPacket.tlv(nav.titleTag, rt)
        }

        tlvs += DashPacket.tlv(nav.primaryManeuverTag, maneuver and 0xFF)
        tlvs += DashPacket.tlv(nav.primaryDistTag, (primaryDist shr 8) and 0xFF, primaryDist and 0xFF)
        tlvs += DashPacket.tlv(nav.primaryUnitTag, primaryUnit and 0xFF)

        if (!projectionOn) {
            tlvs += DashPacket.tlv(nav.secondaryManeuverTag, secondaryManeuver and 0xFF)
            tlvs += DashPacket.tlv(nav.secondaryDistTag, (secondaryDist shr 8) and 0xFF, secondaryDist and 0xFF)
            tlvs += DashPacket.tlv(nav.secondaryUnitTag, secondaryUnit and 0xFF)
        }

        tlvs += DashPacket.tlv(nav.totalDistTag, (totalDist shr 8) and 0xFF, totalDist and 0xFF)
        tlvs += DashPacket.tlv(nav.totalUnitTag, totalUnit and 0xFF)
        tlvs += DashPacket.tlv(
            nav.projectionFlagTag,
            (if (projectionOn) nav.projectionFlagOnByte else nav.projectionFlagOffByte) and 0xFF
        )
        nav.activeNavExtraTlvs.forEach { tlvs += DashPacket.tlv(it) }

        return DashPacket.build(proto, *tlvs.toTypedArray())
    }

    // ── Media now-playing + telephony ─────────────────────────────────────
    private fun mediaField(proto: ProtocolConfig, s: String): ByteArray {
        val maxLen = proto.maxMediaFieldChars.coerceAtLeast(1)
        val t = if (s.length > maxLen) s.substring(0, maxLen) else s
        return t.toByteArray(Charsets.UTF_8)
    }

    fun nowPlaying(profile: DashProfile, title: String, album: String, artist: String): ByteArray {
        val proto = profile.protocol
        val out = ByteArrayOutputStream()
        out.write(mediaField(proto, title)); out.write(0x00)
        out.write(mediaField(proto, album)); out.write(0x00)
        out.write(mediaField(proto, artist))
        return DashPacket.build(proto, DashPacket.tlv(profile.commands.nowPlayingTag, out.toByteArray()))
    }

    fun callNotify(profile: DashProfile, callerName: String): ByteArray {
        val name = mediaField(profile.protocol, callerName)
        return DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.callNotifyTag, name + 0x00.toByte()))
    }

    fun callClear(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.callNotifyTag, byteArrayOf(0x00)))

    fun albumArtFrames(profile: DashProfile, jpeg: ByteArray, chunk: Int = 1000): List<ByteArray> =
        jpeg.toList().chunked(chunk).map { c ->
            DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.albumArtTag, c.toByteArray()))
        }
}
