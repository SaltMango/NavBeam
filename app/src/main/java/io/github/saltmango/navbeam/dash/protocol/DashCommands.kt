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

    // ── Phone status (live 1 Hz heartbeat overrides) ──────────────────────
    const val LEVEL_UNKNOWN = -1
    const val BEARING_NONE = -1
    const val VOLUME_LEVEL_MAX = 10
    private const val VOLUME_BASE = 0x10
    private const val FULL_TURN = 360

    data class PhoneStatus(
        /** 0..100 — on wire as value + 100 (`06:04`). */
        val batteryPercent: Int,
        /** `06:0F`: `0x55` charging/full, `0xAA` not charging. */
        val charging: Boolean,
        /** `06:03`: `0x55` GPS enabled, `0xAA` disabled. */
        val gpsOn: Boolean,
        /** `06:01`: `0x01` cell signal present (level > 0), `0x00` none. */
        val signalPresent: Boolean,
        /** `05:4C`: music volume as `0x10 + level` (0..10), or [LEVEL_UNKNOWN] to keep template byte. */
        val musicLevel: Int = LEVEL_UNKNOWN,
        /** `05:1B`: voice-call volume as `0x10 + level` (0..10), or [LEVEL_UNKNOWN] to keep template byte. */
        val callLevel: Int = LEVEL_UNKNOWN,
        /** `05:2D`: heading in degrees 0..359 (2 bytes BE), or [BEARING_NONE] to keep template bytes. */
        val bearingDeg: Int = BEARING_NONE,
    )

    fun volumeLevel(volume: Int, max: Int): Int {
        if (max <= 0 || volume < 0) return LEVEL_UNKNOWN
        return ((volume * VOLUME_LEVEL_MAX + max / 2) / max).coerceIn(0, VOLUME_LEVEL_MAX)
    }

    // ── Status heartbeat ──────────────────────────────────────────────────
    fun heartbeat(
        profile: DashProfile,
        tempC: Int = profile.commands.heartbeatDefaultTempC,
        status: PhoneStatus? = null,
        callState: CallState = CallState.NONE,
    ): ByteArray {
        val cmd = profile.commands
        val tlvs = cmd.heartbeat.map { item ->
            when (item) {
                HeartbeatItem.Temperature -> DashPacket.tlv(
                    cmd.heartbeatTempTag,
                    (tempC + cmd.heartbeatTempOffset) and 0xFF
                )
                is HeartbeatItem.Static -> {
                    val spec = item.tlv
                    when {
                        spec.type == 0x05 && spec.sub == 0x21 -> DashPacket.tlv(0x05, 0x21, callState.code)
                        status != null -> patchStatusTlv(spec.type, spec.sub, status) ?: DashPacket.tlv(spec)
                        else -> DashPacket.tlv(spec)
                    }
                }
            }
        }.toTypedArray()
        return DashPacket.build(profile.protocol, *tlvs)
    }

    private fun patchStatusTlv(type: Int, sub: Int, status: PhoneStatus): Tlv? = when {
        type == 0x06 && sub == 0x04 -> DashPacket.tlv(0x06, 0x04, status.batteryPercent.coerceIn(0, 100) + 100)
        type == 0x06 && sub == 0x0F -> DashPacket.tlv(0x06, 0x0F, if (status.charging) 0x55 else 0xAA)
        type == 0x06 && sub == 0x03 -> DashPacket.tlv(0x06, 0x03, if (status.gpsOn) 0x55 else 0xAA)
        type == 0x06 && sub == 0x01 -> DashPacket.tlv(0x06, 0x01, if (status.signalPresent) 0x01 else 0x00)
        type == 0x05 && sub == 0x4C && status.musicLevel in 0..VOLUME_LEVEL_MAX ->
            DashPacket.tlv(0x05, 0x4C, VOLUME_BASE + status.musicLevel)
        type == 0x05 && sub == 0x1B && status.callLevel in 0..VOLUME_LEVEL_MAX ->
            DashPacket.tlv(0x05, 0x1B, VOLUME_BASE + status.callLevel)
        type == 0x05 && sub == 0x2D && status.bearingDeg in 0 until FULL_TURN ->
            DashPacket.tlv(0x05, 0x2D, (status.bearingDeg shr 8) and 0xFF, status.bearingDeg and 0xFF)
        else -> null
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

    /** Call state sent in `05:21` on K1G dashes; `callStateAfter` (`05:4D = 0x32`) follows each update. */
    enum class CallState(val code: Int) {
        RINGING(0x0A),
        IN_CALL(0x14),
        CALLING_OUT(0x1E),
        NONE(0x32),
    }

    fun callState(profile: DashProfile, state: CallState): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(0x05, 0x21, state.code))

    fun callStateAfter(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(0x05, 0x4D, 0x32))

    private fun latin1Field(proto: ProtocolConfig, s: String): ByteArray {
        val maxLen = proto.maxMediaFieldChars.coerceAtLeast(1)
        val cut = if (s.length > maxLen) s.substring(0, (maxLen - 1).coerceAtLeast(1)) else s
        return ByteArray(cut.length) { i ->
            val ch = cut[i].code
            if (ch in 0x20..0xFF) ch.toByte() else '?'.code.toByte()
        }
    }

    /**
     * `05:22` caller notification. On K1G dashes, sending the name in plaintext shows nothing;
     * when [sessionKey] is present the Latin-1 NUL-terminated payload is encrypted with
     * `AES/CBC/PKCS5Padding` and prefixed with the 16-byte IV.
     */
    fun callNotify(
        profile: DashProfile,
        callerName: String,
        sessionKey: ByteArray? = null,
        iv: ByteArray = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) },
    ): ByteArray {
        val plain = latin1Field(profile.protocol, callerName) + 0x00.toByte()
        val payload = if (sessionKey != null) {
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(sessionKey, "AES"),
                javax.crypto.spec.IvParameterSpec(iv),
            )
            iv + cipher.doFinal(plain)
        } else {
            plain
        }
        return DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.callNotifyTag, payload))
    }

    fun callClear(profile: DashProfile): ByteArray =
        DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.callNotifyTag, byteArrayOf(0x00)))

    fun albumArtFrames(profile: DashProfile, jpeg: ByteArray, chunk: Int = 1000): List<ByteArray> =
        jpeg.toList().chunked(chunk).map { c ->
            DashPacket.build(profile.protocol, DashPacket.tlv(profile.commands.albumArtTag, c.toByteArray()))
        }
}
