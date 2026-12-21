// Copied from OpenCfMoto (AGPL-3.0): app/src/main/java/dev/zanderp/opencfmoto/aa/VideoDecoder.kt, commit 0abbe2a.
// Adapted from Re-android-auto / headunit-revived (AGPLv3) for NavBeam.
package io.github.saltmango.navbeam.aa

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import io.github.saltmango.navbeam.util.BoundedRelease
import io.github.saltmango.navbeam.util.CodecErrors
import io.github.saltmango.navbeam.util.CodecMetrics
import io.github.saltmango.navbeam.util.CodecNames
import io.github.saltmango.navbeam.util.CodecReport
import java.nio.ByteBuffer
import java.util.Locale

interface VideoDimensionsListener {
    fun onVideoDimensionsChanged(width: Int, height: Int)
}

/**
 * Hardware/software H.264 `MediaCodec` decoder rendering Android Auto frames onto a supplied [Surface].
 *
 * Uses [DecoderStartGuard] for exponential failure backoff and software fallback, [DecoderStallWatch] to
 * detect input-active output stalls without mistaking idle screens for stalls, [NalSplitter] + [SpsParser]
 * for SPS/PPS handling, a dedicated output drain thread, and [BoundedRelease] to keep wedged codec drivers
 * from hanging teardown.
 */
class VideoDecoder {
    companion object {
        private const val TIMEOUT_US = 10_000L
        private const val OUTPUT_POLL_US = 100_000L
        private const val OUTPUT_JOIN_MS = 500L
        private const val STALL_RESTART = "sync_stall"
        private const val RESTART_AFTER_ERRORS = 3

        @Volatile private var candidateReport: String? = null

        internal const val AVC_DECODER_KEY = "decoder video/avc hardware"

        internal fun isCodecConfigData(data: ByteArray, offset: Int, size: Int): Boolean {
            for (i in offset until (offset + size - 4).coerceAtMost(offset + 32)) {
                val header = nalHeaderAfterStartCode(data, i)
                if (header >= 0) return header < offset + size && data[header].toInt() and 0x1F in SPS_AND_PPS
            }
            return false
        }

        private fun nalHeaderAfterStartCode(data: ByteArray, i: Int): Int = when {
            data[i].toInt() != 0 || data[i + 1].toInt() != 0 -> -1
            data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1 -> i + 4
            data[i + 2].toInt() == 1 -> i + 3
            else -> -1
        }

        private val SPS_AND_PPS = 7..8

        internal fun alwaysFlagsConfig(codecName: String?): Boolean {
            val name = codecName?.lowercase(Locale.ROOT) ?: return false
            return name.contains(".rk.") || name.contains("allwinner") || name.contains(".tcc.")
        }

        internal fun flagsAsConfig(isConfig: Boolean, alwaysFlags: Boolean, configured: Boolean): Boolean =
            isConfig && (alwaysFlags || !configured)

        internal fun tooBig(remaining: Int, capacity: Int): Boolean = remaining > capacity

        internal fun fpsOf(frames: Int, elapsedMs: Long): Int = (frames * 1000 / elapsedMs).toInt()

        internal fun fpsWindowOver(elapsedMs: Long): Boolean = elapsedMs >= 1000

        internal fun startedMidChain(dropped: Int, startsOnKeyframe: Boolean): Boolean = dropped > 0 && !startsOnKeyframe

        internal fun restartAfterErrors(consecutive: Int): Boolean = consecutive >= RESTART_AFTER_ERRORS
    }

    private var codec: MediaCodec? = null
    private var codecBufferInfo: MediaCodec.BufferInfo? = null
    private var mSurface: Surface? = null
    private var outputThread: Thread? = null
    @Volatile private var running = false
    private var startTime = 0L

    private var mWidth = 0
    private var mHeight = 0
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var codecConfigured = false
    private var currentCodecName: String? = null
    private var reportedCodec: String? = null

    @Volatile var fallbackWidth = 0
    @Volatile var fallbackHeight = 0

    var dimensionsListener: VideoDimensionsListener? = null
    var onFpsChanged: ((Int) -> Unit)? = null
    private var frameCount = 0
    private var lastFpsLogTime = 0L
    @Volatile var onFirstFrameListener: (() -> Unit)? = null
    @Volatile var lastFrameRenderedMs: Long = 0L

    @Volatile private var decoderNeedsRestart = false
    @Volatile private var decoderRestartReason: String? = null
    private val stallWatch = DecoderStallWatch()

    @Volatile var downstreamBusyMs: () -> Long = { 0L }

    private val startGuard = DecoderStartGuard()

    var onDecoderError: (() -> Unit)? = null
    @Volatile var onFrameLost: ((String) -> Unit)? = null
    private var droppedWhileDown = 0
    @Volatile var onDecoded: ((Long) -> Unit)? = null

    val isRunning: Boolean get() = running
    val videoWidth: Int get() = mWidth
    val videoHeight: Int get() = mHeight

    private fun handleOutputFormatChange(format: MediaFormat) {
        AaLog.i("Output Format Changed: $format")
        val newWidth = try { format.getInteger(MediaFormat.KEY_WIDTH) } catch (_: Exception) { mWidth }
        val newHeight = try { format.getInteger(MediaFormat.KEY_HEIGHT) } catch (_: Exception) { mHeight }
        if (mWidth != newWidth || mHeight != newHeight) {
            AaLog.i("Video dimensions changed via format: ${newWidth}x$newHeight")
            mWidth = newWidth
            mHeight = newHeight
            dimensionsListener?.onVideoDimensionsChanged(mWidth, mHeight)
        }
        try {
            codec?.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        } catch (_: Exception) {
            // Driver may ignore scaling mode after stop; non-fatal.
        }
    }

    fun setSurface(surface: Surface?) {
        synchronized(this) {
            if (mSurface === surface) return
            AaLog.i("New surface set: $surface")
            if (codec != null) stop("New surface")
            startGuard.reset()
            mSurface = surface
            lastFrameRenderedMs = 0L
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun stop(reason: String = "unknown") {
        synchronized(this) {
            running = false
            outputThread?.takeIf { it != Thread.currentThread() }?.let { thread ->
                thread.interrupt()
                joinOutput(thread)
            }
            outputThread = null

            // Call release() directly under BoundedRelease (omitting stop(), which can wedge on some vendor drivers).
            codec?.let { held ->
                CodecMetrics.logBounded("decoder", currentCodecName, held) { AaLog.i(it) }
                BoundedRelease.run(
                    task = {
                        try {
                            held.release()
                        } catch (e: Exception) {
                            AaLog.e("Error releasing decoder", e)
                        }
                    },
                    joinMs = BoundedRelease.RELEASE_JOIN_MS,
                    onStuck = {
                        AaLog.w("Decoder release did not return in ${BoundedRelease.RELEASE_JOIN_MS} ms; continuing")
                    },
                )
            }

            codec = null
            codecBufferInfo = null
            codecConfigured = false
            if (!reason.startsWith("restart")) {
                sps = null
                pps = null
                mWidth = 0
                mHeight = 0
            }
            lastFrameRenderedMs = 0L
            AaLog.i("Decoder stopped: $reason")
        }
    }

    private fun joinOutput(thread: Thread) {
        var interrupted = false
        val deadline = SystemClock.elapsedRealtime() + OUTPUT_JOIN_MS
        while (thread.isAlive) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) break
            try {
                thread.join(left)
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private fun scheduleRestart(reason: String) {
        decoderRestartReason = reason
        decoderNeedsRestart = true
    }

    fun decode(buffer: ByteArray, offset: Int, size: Int) {
        if (size <= 0) return
        synchronized(this) {
            stallWatch.onInput(SystemClock.elapsedRealtime())
            if (decoderNeedsRestart) {
                AaLog.w("Decoder restart requested: $decoderRestartReason")
                if (decoderRestartReason == STALL_RESTART && startGuard.stalled()) {
                    AaLog.w("Decoder stalled twice: switching to software decoder for the rest of the session")
                }
                stop("restart: $decoderRestartReason")
                decoderNeedsRestart = false
                decoderRestartReason = null
                onDecoderError?.invoke()
            }

            if (codec == null) {
                startWith(buffer, offset, size)
                if (codec == null) {
                    droppedWhileDown++
                    return
                }
                tellIfStartedMidChain(buffer, offset, size)
            }

            val buf = ByteBuffer.wrap(buffer, offset, size)
            while (buf.hasRemaining()) {
                if (!feedInputBuffer(buf)) return
            }
        }
    }

    private fun tellIfStartedMidChain(buffer: ByteArray, offset: Int, size: Int) {
        val dropped = droppedWhileDown
        droppedWhileDown = 0
        if (startedMidChain(dropped, AaStats.hasIdr(buffer, offset, size))) {
            onFrameLost?.invoke("$dropped picture(s) dropped before the decoder started")
        }
    }

    private fun startWith(buffer: ByteArray, offset: Int, size: Int) {
        if (!codecConfigured) {
            scanAndApplyConfig(buffer, offset, size)
            if (mWidth == 0 && fallbackWidth > 0 && fallbackHeight > 0) {
                AaLog.i("Fallback to negotiated dimensions: ${fallbackWidth}x$fallbackHeight")
                mWidth = fallbackWidth
                mHeight = fallbackHeight
                dimensionsListener?.onVideoDimensionsChanged(mWidth, mHeight)
            }
        }
        val sized = mWidth != 0 && mHeight != 0
        if (mSurface?.isValid == true && sized && startGuard.mayTry(SystemClock.elapsedRealtime())) {
            start(mWidth, mHeight)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun scanAndApplyConfig(buffer: ByteArray, offset: Int, size: Int) {
        val empty = NalSplitter.forEachNalUnit(buffer, offset, size) { nalData, headerLen ->
            val nalFirstByte = nalData[headerLen].toInt()
            val nalType = nalFirstByte and 0x1F
            if (nalType == 7) {
                sps = nalData
                try {
                    val offsetInNal = if (sps!![2].toInt() == 1) 3 else 4
                    SpsParser.parse(sps!!, offsetInNal, sps!!.size - offsetInNal)?.let {
                        if (mWidth != it.width || mHeight != it.height) {
                            AaLog.i("H.264 SPS parsed: ${it.width}x${it.height}")
                            mWidth = it.width
                            mHeight = it.height
                            dimensionsListener?.onVideoDimensionsChanged(mWidth, mHeight)
                        }
                    }
                } catch (e: Exception) {
                    AaLog.e("Failed to parse SPS data", e)
                }
            } else if (nalType == 8) {
                pps = nalData
            }
            if (sps != null) codecConfigured = true
        }
        if (empty > 0 && !emptyNalLogged) {
            emptyNalLogged = true
            AaLog.w("H.264: a NAL unit with no bytes after its start code was skipped (said once)")
        }
    }

    private var emptyNalLogged = false

    @Suppress("TooGenericExceptionCaught")
    private fun start(width: Int, height: Int) {
        try {
            startTime = System.nanoTime()
            val mimeType = MediaFormat.MIMETYPE_VIDEO_AVC
            val bestCodec = (
                if (startGuard.useSoftware) {
                    findBestCodec(mimeType, false, width, height)
                } else {
                    CodecNames.pick(AVC_DECODER_KEY) { findBestCodec(mimeType, true, width, height) }
                }
                ) ?: error("No decoder available for $mimeType")
            this.currentCodecName = bestCodec

            codec = MediaCodec.createByCodecName(bestCodec)
            codecBufferInfo = MediaCodec.BufferInfo()

            val format = MediaFormat.createVideoFormat(mimeType, width, height)
            if (sps != null) format.setByteBuffer("csd-0", ByteBuffer.wrap(sps!!))
            if (pps != null) format.setByteBuffer("csd-1", ByteBuffer.wrap(pps!!))
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
            val lowLatency = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && startGuard.lowLatency
            if (lowLatency) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)

            val activeSurface = mSurface
            check(activeSurface != null && activeSurface.isValid) { "Surface not valid" }

            AaLog.i("Configuring decoder: $bestCodec for ${width}x${height} (low latency: $lowLatency)")
            codec?.configure(format, activeSurface, null, 0)
            try {
                codec?.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            } catch (_: Exception) {
                // Non-fatal if driver rejects scaling mode before start.
            }
            codec?.start()
            stallWatch.reset()

            running = true
            startGuard.worked()
            outputThread = Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                outputThreadLoop()
            }.apply {
                name = "AaVideoDecoder-Output"
                isDaemon = true
                start()
            }

            AaLog.i("Codec initialized: $bestCodec")
            reportChoice(bestCodec, width, height)
        } catch (e: Exception) {
            startGuard.failed(SystemClock.elapsedRealtime())
            AaLog.e(
                "Failed to start decoder (${startGuard.failuresInARow} in a row; next try in " +
                    "${DecoderStartGuard.backoffMs(startGuard.failuresInARow)} ms" +
                    "${if (startGuard.useSoftware) ", software decoder next" else ""}): " +
                    CodecErrors.describe(e, currentCodecName),
                e,
            )
            try {
                codec?.release()
            } catch (_: Exception) {
                // Already failed during configure/start.
            }
            codec = null
            running = false
        }
    }

    private fun shouldAlwaysFlagConfig(): Boolean = alwaysFlagsConfig(currentCodecName)

    @Suppress("TooGenericExceptionCaught")
    private fun feedInputBuffer(buffer: ByteBuffer): Boolean {
        val currentCodec = codec ?: return false
        try {
            var inputIndex = -1
            var attempts = 0
            while (attempts < 30 && running) {
                inputIndex = currentCodec.dequeueInputBuffer(TIMEOUT_US)
                if (inputIndex >= 0) break
                attempts++
            }
            if (inputIndex < 0) {
                AaLog.e("Input buffer feed failed (full)")
                onFrameLost?.invoke("no input buffer free in the decoder")
                return false
            }

            val inputBuffer = currentCodec.getInputBuffer(inputIndex) ?: return false
            inputBuffer.clear()
            val capacity = inputBuffer.capacity()

            val isConfig = buffer.hasArray() && isCodecConfigData(buffer.array(), buffer.position(), buffer.remaining())
            val flags = if (flagsAsConfig(isConfig, shouldAlwaysFlagConfig(), codecConfigured)) {
                MediaCodec.BUFFER_FLAG_CODEC_CONFIG
            } else {
                0
            }

            if (tooBig(buffer.remaining(), capacity)) {
                AaLog.w("Frame too large: ${buffer.remaining()} > $capacity, dropped; asking for a keyframe")
                buffer.position(buffer.limit())
                currentCodec.queueInputBuffer(inputIndex, 0, 0, 0, 0)
                onDecoderError?.invoke()
                return false
            }
            inputBuffer.put(buffer)

            inputBuffer.flip()
            val pts = (System.nanoTime() - startTime) / 1000
            currentCodec.queueInputBuffer(inputIndex, 0, inputBuffer.limit(), pts, flags)
            return true
        } catch (e: Exception) {
            AaLog.e("Error feeding input buffer (${CodecErrors.describe(e, currentCodecName)})", e)
            onFrameLost?.invoke("the decoder failed on a picture")
            return false
        }
    }

    private var waitExcusedLogged = false

    private fun stallRestartDue(now: Long): Boolean {
        val busyMs = downstreamBusyMs()
        if (stallWatch.restartDue(now, busyMs)) return true
        if (!stallWatch.isStalled(now)) {
            waitExcusedLogged = false
        } else if (!waitExcusedLogged) {
            waitExcusedLogged = true
            AaLog.w("decoder wait not counted as a stall: downstream busy for ${busyMs}ms")
        }
        return false
    }

    @Suppress("TooGenericExceptionCaught")
    private fun outputThreadLoop() {
        AaLog.i("Output thread started")
        var consecutiveErrors = 0

        while (running) {
            val currentCodec = codec
            val bufferInfo = codecBufferInfo
            if (currentCodec == null || bufferInfo == null) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            try {
                val outputIndex = currentCodec.dequeueOutputBuffer(bufferInfo, OUTPUT_POLL_US)
                if (outputIndex >= 0) {
                    currentCodec.releaseOutputBuffer(outputIndex, true)
                    onDecoded?.invoke((System.nanoTime() - startTime) / 1000 - bufferInfo.presentationTimeUs)
                    lastFrameRenderedMs = SystemClock.elapsedRealtime()
                    stallWatch.onOutput()
                    consecutiveErrors = 0
                    onFirstFrameListener?.let { listener ->
                        listener()
                        onFirstFrameListener = null
                    }

                    frameCount++
                    val now = System.currentTimeMillis()
                    val elapsed = now - lastFpsLogTime
                    if (fpsWindowOver(elapsed)) {
                        if (lastFpsLogTime != 0L) onFpsChanged?.invoke(fpsOf(frameCount, elapsed))
                        frameCount = 0
                        lastFpsLogTime = now
                    }
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    handleOutputFormatChange(currentCodec.outputFormat)
                }

                val now = SystemClock.elapsedRealtime()
                if (stallRestartDue(now)) {
                    AaLog.w(
                        "Decoder stall detected (no output for ${stallWatch.waitingMs(now)}ms, " +
                            "input ${stallWatch.inputGapMs(now)}ms ago). Forcing restart.",
                    )
                    scheduleRestart(STALL_RESTART)
                    break
                }
            } catch (e: Exception) {
                if (running) {
                    consecutiveErrors++
                    AaLog.w("Codec exception in output thread (attempt $consecutiveErrors): ${CodecErrors.describe(e, currentCodecName)}")
                    if (restartAfterErrors(consecutiveErrors)) {
                        AaLog.e("Too many consecutive exceptions in output thread. Forcing restart.")
                        scheduleRestart("sync_consecutive_errors")
                        break
                    }
                    try {
                        Thread.sleep(50)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }
        AaLog.i("Output thread stopped")
    }

    private fun findBestCodec(mimeType: String, preferHardware: Boolean, width: Int, height: Int): String? {
        val codecInfos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.toList()
        val infos = codecInfos.filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mimeType, true) } }
        candidateReport = CodecReport.candidates(infos.map { candidateOf(it, mimeType, width, height) })
        val hw = infos.find { isHardwareAccelerated(it) }
        val sw = infos.find { !isHardwareAccelerated(it) }
        val selected = if (preferHardware && hw != null) hw.name else sw?.name ?: hw?.name
        AaLog.i("findBestCodec: hw=${hw?.name}, sw=${sw?.name}, preferHardware=$preferHardware, selected=$selected")
        return selected
    }

    private fun candidateOf(info: MediaCodecInfo, mimeType: String, width: Int, height: Int): CodecReport.Candidate {
        val caps = runCatching { info.getCapabilitiesForType(mimeType) }.getOrNull()
        return CodecReport.Candidate(
            name = info.name,
            hardware = isHardwareAccelerated(info),
            sizeSupported = runCatching { caps?.videoCapabilities?.isSizeSupported(width, height) }.getOrNull(),
            baselineSupported = caps?.profileLevels?.any { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline },
        )
    }

    private fun reportChoice(chosen: String, width: Int, height: Int) {
        if (chosen == reportedCodec) return
        reportedCodec = chosen
        runCatching {
            val hardware = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .firstOrNull { it.name == chosen }
                ?.let { isHardwareAccelerated(it) }
            AaLog.i(CodecReport.line("decoder", MediaFormat.MIMETYPE_VIDEO_AVC, "${width}x$height", candidateReport ?: "not listed", chosen, hardware))
        }
    }

    private fun isHardwareAccelerated(info: MediaCodecInfo): Boolean = info.isHardwareAccelerated
}

private class SpsEndOfData : RuntimeException("SPS ended before expected bits")

private class BitReader(private val buffer: ByteArray, private val offset: Int, private val size: Int) {
    private var bitPosition = offset * 8
    private val bitLimit = (offset + size) * 8

    fun readBit(): Int {
        if (bitPosition >= bitLimit) throw SpsEndOfData()
        return (buffer[bitPosition / 8].toInt() shr (7 - (bitPosition++ % 8))) and 1
    }

    fun readBits(count: Int): Int {
        var res = 0
        repeat(count) { res = (res shl 1) or readBit() }
        return res
    }

    fun readUE(): Int {
        var zeros = 0
        while (readBit() == 0) {
            zeros++
            if (zeros > MAX_EXP_GOLOMB_ZEROS) throw SpsEndOfData()
        }
        return if (zeros == 0) 0 else (1 shl zeros) - 1 + readBits(zeros)
    }

    fun readSE(): Int {
        val codeNum = readUE()
        return if (codeNum % 2 == 1) (codeNum + 1) / 2 else -(codeNum / 2)
    }

    private companion object {
        const val MAX_EXP_GOLOMB_ZEROS = 30
    }
}

data class SpsData(val width: Int, val height: Int)

internal object SpsParser {
    private val HIGH_PROFILES = listOf(100, 110, 122, 244, 44, 83, 86, 118, 128)
    private const val MAX_REF_FRAMES_IN_POC_CYCLE = 255

    fun parse(sps: ByteArray, offset: Int, size: Int): SpsData? {
        try {
            val reader = BitReader(sps, offset, size)
            reader.readBits(8)
            val profileIdc = reader.readBits(8)
            reader.readBits(16)
            reader.readUE()
            if (profileIdc in HIGH_PROFILES) skipHighProfileFields(reader)
            reader.readUE()
            if (!skipPicOrderCount(reader)) return null
            reader.readUE()
            reader.readBit()
            val w = (reader.readUE() + 1) * 16
            val hMap = reader.readUE()
            val mbs = reader.readBit()
            val h = (2 - mbs) * (hMap + 1) * 16
            if (mbs == 0) reader.readBit()
            reader.readBit()
            if (reader.readBit() == 1) {
                val l = reader.readUE()
                val r = reader.readUE()
                val t = reader.readUE()
                val b = reader.readUE()
                return SpsData(w - (l + r) * 2, h - (t + b) * 2)
            }
            return SpsData(w, h)
        } catch (_: Exception) {
            return null
        }
    }

    private fun skipHighProfileFields(reader: BitReader) {
        val chroma = reader.readUE()
        if (chroma == 3) reader.readBit()
        reader.readUE()
        reader.readUE()
        reader.readBit()
        if (reader.readBit() == 1) {
            repeat(if (chroma != 3) 8 else 12) { skipScalingList(reader, if (it < 6) 16 else 64) }
        }
    }

    private fun skipScalingList(reader: BitReader, size: Int) {
        if (reader.readBit() == 0) return
        var last = 8
        repeat(size) {
            val next = Math.floorMod(last + reader.readSE(), 256)
            if (next == 0) return
            last = next
        }
    }

    private fun skipPicOrderCount(reader: BitReader): Boolean {
        when (reader.readUE()) {
            0 -> reader.readUE()
            1 -> {
                reader.readBit()
                reader.readSE()
                reader.readSE()
                val cycle = reader.readUE()
                if (cycle > MAX_REF_FRAMES_IN_POC_CYCLE) return false
                repeat(cycle) { reader.readSE() }
            }
        }
        return true
    }
}
