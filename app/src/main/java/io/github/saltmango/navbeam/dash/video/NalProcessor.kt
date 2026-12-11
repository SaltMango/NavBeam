package io.github.saltmango.navbeam.dash.video

import io.github.saltmango.navbeam.core.AppLog

/**
 * Splits Annex-B H.264 output from MediaCodec into individual NAL units and
 * applies the active display profile's NAL framing rules (`prependSpsPpsToIdr`,
 * `forceSpsBaseline`, `dropSeiAndAud`, `h264LevelIdc`).
 */
class NalProcessor(
    private val onSpsProfileMismatch: () -> Unit = {},
    private val prependSpsPpsToIdr: Boolean,
    private val forceSpsBaseline: Boolean,
    private val dropSeiAndAud: Boolean,
    private val h264LevelIdc: Int,
    private val onNalSlice: ((ByteArray, Int, Int, Boolean) -> Unit)? = null,
    private val onNal: (ByteArray, Boolean) -> Unit,
) {
    companion object {
        fun levelIdcFromString(level: String): Int = when (level.trim()) {
            "3.0", "3" -> 30
            "3.1"      -> 31
            "3.2"      -> 32
            "4.0", "4" -> 40
            "4.1"      -> 41
            "4.2"      -> 42
            "5.0", "5" -> 50
            "5.1"      -> 51
            else       -> 41
        }
    }

    private val START_CODE_4 = byteArrayOf(0, 0, 0, 1)
    private val TAG = "NalProcessor"

    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var loggedParams = false
    private var idrCount = 0

    /** Scan Annex-B stream on 4-byte or 3-byte start codes without intermediate NAL array copies. */
    fun process(annexB: ByteArray) {
        var start = -1
        var i = 0
        while (i < annexB.size) {
            if (annexB[i] == 0.toByte() && i + 2 < annexB.size && annexB[i + 1] == 0.toByte()) {
                if (i + 3 < annexB.size && annexB[i + 2] == 0.toByte() && annexB[i + 3] == 1.toByte()) {
                    if (start in 0 until i) handleNal(annexB, start, i - start)
                    start = i + 4
                    i += 4
                    continue
                }
                if (annexB[i + 2] == 1.toByte()) {
                    if (start in 0 until i) handleNal(annexB, start, i - start)
                    start = i + 3
                    i += 3
                    continue
                }
            }
            i++
        }
        if (start in 0 until annexB.size) {
            handleNal(annexB, start, annexB.size - start)
        }
    }

    private fun handleNal(data: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        when (val type = data[offset].toInt() and 0x1F) {
            7 -> {
                val rawSps = data.copyOfRange(offset, offset + length)
                val normalized = if (forceSpsBaseline) normalizeSpsBaselineInPlace(rawSps) else rawSps
                sps = normalized
                if (!prependSpsPpsToIdr) emitSlice(normalized, 0, normalized.size, false)
            }
            8 -> {
                val ppsCopy = data.copyOfRange(offset, offset + length)
                pps = ppsCopy
                if (!prependSpsPpsToIdr) emitSlice(ppsCopy, 0, ppsCopy.size, false)
            }
            5 -> emitIdr(data, offset, length)
            6, 9 -> if (!dropSeiAndAud) emitSlice(data, offset, length, false)
            else -> if (type in 1..4 || type in 10..12) emitSlice(data, offset, length, false)
        }
    }

    private fun emitSlice(data: ByteArray, offset: Int, length: Int, isKey: Boolean) {
        val sliceCb = onNalSlice
        if (sliceCb != null) {
            sliceCb(data, offset, length, isKey)
        } else {
            val out = if (offset == 0 && length == data.size) data else data.copyOfRange(offset, offset + length)
            onNal(out, isKey)
        }
    }

    /**
     * Normalize SPS profile/constraint/level bytes to Baseline with the profile's
     * target level IDC when required by the active display profile.
     */
    private fun normalizeSpsBaselineInPlace(sps: ByteArray): ByteArray {
        if (sps.size >= 4 && (sps[0].toInt() and 0x1F) == 7) {
            val profile = sps[1].toInt() and 0xFF
            if (profile != 0x42) {
                AppLog.w(TAG, "Detected non-Baseline SPS profile: 0x${profile.toString(16).uppercase()}. Triggering fallback...")
                onSpsProfileMismatch()
            }
            sps[1] = 0x42.toByte()
            sps[2] = 0x00.toByte()
            sps[3] = (h264LevelIdc and 0xFF).toByte()
        }
        return sps
    }

    private fun emitIdr(data: ByteArray, offset: Int, length: Int) {
        if (!prependSpsPpsToIdr) {
            if (++idrCount <= 3) AppLog.w(TAG, "emit IDR #$idrCount (${length}B standalone)")
            emitSlice(data, offset, length, true)
            return
        }
        val s = sps
        val p = pps
        if (!loggedParams && s != null && p != null) {
            loggedParams = true
            AppLog.i(TAG) { "SPS=${s.hex()} PPS=${p.hex()}" }
        }
        if (s == null || p == null) {
            AppLog.w(TAG, "IDR with no SPS/PPS cached — display may not decode")
            if (++idrCount <= 3) AppLog.w(TAG, "emit IDR #$idrCount (${length}B bundled)")
            emitSlice(data, offset, length, true)
            return
        }
        val out = ByteArray(s.size + 4 + p.size + 4 + length)
        var pos = 0
        s.copyInto(out, pos); pos += s.size
        START_CODE_4.copyInto(out, pos); pos += 4
        p.copyInto(out, pos); pos += p.size
        START_CODE_4.copyInto(out, pos); pos += 4
        data.copyInto(out, pos, startIndex = offset, endIndex = offset + length)
        if (++idrCount <= 3) AppLog.w(TAG, "emit IDR #$idrCount (${out.size}B bundled)")
        emitSlice(out, 0, out.size, true)
    }

    private fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }
}
