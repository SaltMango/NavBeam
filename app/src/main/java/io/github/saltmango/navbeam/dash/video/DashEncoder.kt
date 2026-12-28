package io.github.saltmango.navbeam.dash.video

import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface

/**
 * MediaCodec H.264 encoder configured by the active display profile
 * (resolution, FPS hint, CBR bitrate, and AVC level) with asynchronous callback draining
 * for minimal end-to-end encode latency.
 */
class DashEncoder(
    private val onEncodedData: (ByteArray, Boolean) -> Unit,
    private val forceSoftware: Boolean = false,
    val width: Int,
    val height: Int,
    val fps: Int,
    val initialBitrate: Int,
    val h264Level: String,
    private val onEncodedDataWithPts: ((ByteArray, Boolean, Long) -> Unit)? = null,
    private val keyframeCap: KeyframeCap = KeyframeCap(),
    private val transitions: TransitionGuard = TransitionGuard(),
    private val openingKind: TransitionKind = TransitionKind.OPENING,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) : EncoderWrapper {
    companion object {
        const val ENCODER_RELEASE_TIMEOUT_MS = 15_000L

        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val I_FRAME_INTERVAL_SEC = 1
        private const val REPEAT_PREVIOUS_FRAME_AFTER_US = 900_000L
        private const val SYNC_COALESCE_MS = 500L
        private const val MAX_TRANSITION_FALLBACKS = 2
        private const val FEATURE_QP_BOUNDS = "qp-bounds"
        private const val FEATURE_INTRA_REFRESH = "intra-refresh"
        private const val TAG = "DashEncoder"
    }

    private val paramLock = Any()
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var callbackThread: HandlerThread? = null
    private var callbackHandler: Handler? = null
    var encoderName: String = ""; private set
    @Volatile private var activeIsSoftware: Boolean = false

    override fun isSoftware(): Boolean = activeIsSoftware

    /** Surface created via [MediaCodec.createInputSurface] when encoding from OpenGL ES, or null. */
    fun inputSurfaceOrNull(): Surface? = inputSurface

    private var baseBitrate = initialBitrate
    private var currentAppliedBitrate = initialBitrate
    private val bitrateBundle = Bundle(1)
    private val syncBundle = Bundle(1).apply {
        putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    }
    private val refreshPeriodFrames = fps.coerceAtLeast(1)

    @Volatile private var released = false
    @Volatile private var asyncError: MediaCodec.CodecException? = null
    @Volatile private var parameterSetBytes = 0
    @Volatile private var guardToken = 0
    @Volatile private var lastKeyframeOutMs = 0L
    @Volatile private var lastSyncRequestMs = 0L
    private var firstFramePtsUs = -1L
    private var lastPtsMs = 0L

    override fun prepare() {
        released = false
        asyncError = null
        parameterSetBytes = 0
        lastKeyframeOutMs = 0L
        lastSyncRequestMs = 0L
        firstFramePtsUs = -1L
        lastPtsMs = 0L
        synchronized(paramLock) {
            baseBitrate = initialBitrate
            currentAppliedBitrate = keyframeCap.effective(initialBitrate)
        }

        val thread = HandlerThread("DashEncoderCallback").apply { start() }
        val handler = Handler(thread.looper)
        callbackThread = thread
        callbackHandler = handler

        val fullFormat = buildFormat(includeLevel = true, includeLowLatency = true)
        val mediaTekDefault = !forceSoftware && MediaTekPhone.current
        val preferSoftware = forceSoftware || mediaTekDefault
        val name = if (preferSoftware) selectSoftwareEncoder(fullFormat) else selectHardwareEncoder(fullFormat)

        val callback = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit

            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                Log.w(TAG, "Async MediaCodec error: ${e.message}")
                asyncError = e
            }

            override fun onOutputBufferAvailable(
                codec: MediaCodec,
                index: Int,
                info: MediaCodec.BufferInfo,
            ) {
                if (released) return
                try {
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                    val ptsMs = if (isConfig) {
                        lastPtsMs
                    } else {
                        val ptsUs = info.presentationTimeUs
                        if (firstFramePtsUs < 0L) firstFramePtsUs = ptsUs
                        ((ptsUs - firstFramePtsUs) / 1000L).coerceAtLeast(0L).also { lastPtsMs = it }
                    }
                    val buf = codec.getOutputBuffer(index)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val data = ByteArray(info.size).also { buf.get(it) }
                        if (isConfig) {
                            parameterSetBytes = info.size
                        } else if (isKey) {
                            val now = clockMs()
                            lastKeyframeOutMs = now
                            val sent = KeyframeCap.sentBytes(data, parameterSetBytes)
                            keyframeCap.onKeyframe(sent)?.let { applyEffectiveBitrate(it) }
                            transitions.keyframe(now, sent, guardToken).line?.let { Log.i(TAG, it) }
                        }
                        if (onEncodedDataWithPts != null) {
                            onEncodedDataWithPts.invoke(data, isKey, ptsMs)
                        } else {
                            onEncodedData(data, isKey)
                        }
                    }
                } catch (e: IllegalStateException) {
                    if (!released) Log.w(TAG, "Output buffer callback failed: ${e.message}")
                } finally {
                    runCatching { codec.releaseOutputBuffer(index, false) }
                }
            }
        }

        val tryCreate: (String?, MediaFormat) -> MediaCodec = { codecName, fmt ->
            val created = if (codecName != null) MediaCodec.createByCodecName(codecName)
            else MediaCodec.createEncoderByType(MIME)
            var surface: Surface? = null
            try {
                encoderName = created.name
                activeIsSoftware = created.codecInfo.isSoftwareOnly ||
                    MediaTekPhone.isAndroidSoftwareEncoder(encoderName)
                val reason = when {
                    forceSoftware -> "forcedSoftware=true"
                    mediaTekDefault && activeIsSoftware -> "default: MediaTek"
                    mediaTekDefault -> "default: MediaTek requested, fell back to hardware"
                    else -> "hardware"
                }
                Log.i(TAG, "Encoder: $encoderName ($reason)")
                val accepts = probeAccepts(created)
                val defaultQp = defaultQpIMin(created)
                val relaxedQp = TransitionPolicy.relaxedQp(defaultQp)
                val applyFloor = TransitionPolicy.containment(openingKind, accepts) == Containment.HARD_CAP
                if (applyFloor) {
                    TransitionPolicy.floorFormatKeys().forEach { (k, v) -> fmt.setInteger(k, v) }
                }
                created.setCallback(callback, handler)
                var floorActive = applyFloor
                try {
                    created.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (e: RuntimeException) {
                    if (!floorActive) throw e
                    // Retry without QP floor when a codec advertises qp-bounds but rejects the key.
                    Log.w(TAG, "Codec $encoderName rejected QP floor: ${e.message}. Retrying without it...")
                    fmt.removeKey(TransitionPolicy.KEY_QP_I_MIN)
                    floorActive = false
                    created.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
                surface = created.createInputSurface()
                created.start()
                val floorEchoed = if (floorActive) {
                    runCatching { created.inputFormat.containsKey(TransitionPolicy.KEY_QP_I_MIN) }.getOrNull()
                } else {
                    null
                }
                val appliedContainment = if (floorActive) Containment.HARD_CAP else Containment.NONE
                guardToken = transitions.opened(openingKind, appliedContainment, accepts, relaxedQp)
                Log.i(TAG, TransitionPolicy.sessionLine(encoderName, accepts, openingKind, floorEchoed))
                inputSurface = surface
                created
            } catch (t: Throwable) {
                runCatching { surface?.release() }
                runCatching { created.release() }
                throw t
            }
        }

        try {
            codec = runCatching { tryCreate(name, fullFormat) }.getOrElse { e1 ->
                Log.w(TAG, "Encoder $name rejected full format: ${e1.message}. Retrying without level...")
                runCatching { tryCreate(name, buildFormat(includeLevel = false, includeLowLatency = true)) }.getOrElse { e2 ->
                    Log.w(TAG, "Encoder $name rejected low-latency format: ${e2.message}. Retrying minimal...")
                    runCatching { tryCreate(name, buildFormat(includeLevel = false, includeLowLatency = false)) }.getOrElse { e3 ->
                        Log.w(TAG, "Named encoder failed: ${e3.message}. Falling back to default encoder...")
                        runCatching { tryCreate(null, buildFormat(includeLevel = true, includeLowLatency = false)) }.getOrElse {
                            tryCreate(null, buildFormat(includeLevel = false, includeLowLatency = false))
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            thread.quitSafely()
            callbackThread = null
            callbackHandler = null
            throw t
        }
    }

    override fun release() {
        released = true
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        callbackThread?.quitSafely()
        runCatching { callbackThread?.join(500) }
        callbackThread = null
        callbackHandler = null
        asyncError = null
        activeIsSoftware = false
        parameterSetBytes = 0
        lastKeyframeOutMs = 0L
        lastSyncRequestMs = 0L
        firstFramePtsUs = -1L
        lastPtsMs = 0L
        synchronized(paramLock) {
            baseBitrate = initialBitrate
            currentAppliedBitrate = initialBitrate
        }
    }

    override fun renderFrame(drawBlock: (Canvas) -> Unit) {
        val surface = inputSurface ?: return
        val canvas = try {
            surface.lockHardwareCanvas()
        } catch (_: Exception) {
            return
        }
        try {
            drawBlock(canvas)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    override fun drain() {
        asyncError?.let { err ->
            asyncError = null
            throw err
        }
    }

    override fun requestBitrate(bitrate: Int) {
        val target = synchronized(paramLock) {
            baseBitrate = bitrate
            val effective = keyframeCap.effective(bitrate)
            if (effective == currentAppliedBitrate) return
            currentAppliedBitrate = effective
            effective
        }
        applyBitrateBundle(target)
    }

    override fun requestSyncFrame() {
        sendSyncFrame(force = false)
    }

    override fun beginTransition(kind: TransitionKind, ramp: Boolean): Containment {
        val now = clockMs()
        if (ramp) {
            if (transitions.rampWanted(now)) {
                transitions.rampStarted(now)
                keyframeCap.startRamp()?.let { applyEffectiveBitrate(it) }
            } else {
                Log.d(TAG, "transition ${kind.label}: ramp skipped (started ${transitions.sinceRampMs(now)} ms ago)")
            }
        }
        var begun = transitions.begin(kind, now)
        Log.i(TAG, begun.line)
        var attempts = 0
        while (begun.acts.isNotEmpty() && !applyTransitionActs(begun.acts)) {
            if (++attempts > MAX_TRANSITION_FALLBACKS) break
            begun = transitions.fallback(now)
            Log.i(TAG, begun.line)
        }
        if (begun.askSync) {
            sendSyncFrame(force = true)
        }
        return begun.containment
    }

    override fun startRamp() {
        transitions.rampStarted(clockMs())
        keyframeCap.startRamp()?.let { applyEffectiveBitrate(it) }
    }

    override fun tickTransitions() {
        val tick = transitions.tick(clockMs())
        tick.line?.let { Log.i(TAG, it) }
        if (tick.acts.isNotEmpty()) {
            val applied = applyTransitionActs(tick.acts)
            if (!applied) {
                val nonSync = tick.acts.filter { it != TransitionAct.SYNC_FRAME }
                if (nonSync.isNotEmpty()) applyTransitionActs(nonSync)
                if (TransitionAct.SYNC_FRAME in tick.acts) sendSyncFrame(force = true)
            }
        }
        if (tick.safetyKeyframe) {
            sendSyncFrame(force = true)
        }
    }

    private fun applyEffectiveBitrate(change: KeyframeCap.Change) {
        val target = synchronized(paramLock) {
            val effective = keyframeCap.effective(baseBitrate)
            if (effective == currentAppliedBitrate) return
            currentAppliedBitrate = effective
            effective
        }
        Log.i(TAG, KeyframeCap.changeLine(change, target))
        applyBitrateBundle(target)
    }

    private fun applyBitrateBundle(bps: Int) {
        val c = codec ?: return
        synchronized(paramLock) {
            bitrateBundle.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps)
            runCatching {
                c.setParameters(bitrateBundle)
            }.onFailure { Log.w(TAG, "requestBitrate($bps) failed: ${it.message}") }
        }
    }

    private fun sendSyncFrame(force: Boolean) {
        val c = codec ?: return
        val now = clockMs()
        if (!force) {
            if (transitions.gradualOn) {
                Log.d(TAG, "sync frame skipped: gradual refresh active")
                return
            }
            if ((lastKeyframeOutMs > 0L && now - lastKeyframeOutMs < SYNC_COALESCE_MS) ||
                (lastSyncRequestMs > 0L && now - lastSyncRequestMs < SYNC_COALESCE_MS)
            ) {
                Log.d(TAG, "sync frame coalesced with recent IDR")
                return
            }
        }
        lastSyncRequestMs = now
        runCatching {
            c.setParameters(syncBundle)
            Log.d(TAG, if (force) "IDR sync frame requested (forced)" else "IDR sync frame requested")
        }.onFailure { Log.w(TAG, "requestSyncFrame failed: ${it.message}") }
    }

    private fun applyTransitionActs(acts: List<TransitionAct>): Boolean {
        val c = codec ?: return false
        val (keys, sync) = TransitionPolicy.parameters(acts, refreshPeriodFrames, transitions.relaxedQp)
        if (keys.isNotEmpty()) {
            val bundle = Bundle(keys.size)
            keys.forEach { (k, v) -> bundle.putInt(k, v) }
            val ok = runCatching { c.setParameters(bundle) }
                .onFailure { Log.w(TAG, "transition parameters ${keys.keys} failed: ${it.message}") }
                .isSuccess
            if (!ok) return false
        }
        if (sync) sendSyncFrame(force = true)
        return true
    }

    private fun probeAccepts(c: MediaCodec): CodecAccepts = runCatching {
        val caps = c.codecInfo.getCapabilitiesForType(MIME)
        val qpBounds = runCatching { caps.isFeatureSupported(FEATURE_QP_BOUNDS) }.getOrNull()
        val intraRefresh = runCatching { caps.isFeatureSupported(FEATURE_INTRA_REFRESH) }.getOrNull()
        TransitionPolicy.acceptsFrom(Build.VERSION.SDK_INT, qpBounds, intraRefresh)
    }.getOrDefault(CodecAccepts.NONE)

    private fun defaultQpIMin(c: MediaCodec): Int? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val fmt = c.codecInfo.getCapabilitiesForType(MIME).defaultFormat
        if (fmt.containsKey(TransitionPolicy.KEY_QP_I_MIN)) {
            fmt.getInteger(TransitionPolicy.KEY_QP_I_MIN)
        } else {
            null
        }
    }.getOrNull()

    private fun buildFormat(includeLevel: Boolean, includeLowLatency: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            val initialAsk = synchronized(paramLock) { keyframeCap.effective(baseBitrate) }
            setInteger(MediaFormat.KEY_BIT_RATE, initialAsk)
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            )
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
            setInteger(
                MediaFormat.KEY_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
            )
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, REPEAT_PREVIOUS_FRAME_AFTER_US)
            if (includeLevel) {
                setInteger(MediaFormat.KEY_LEVEL, resolveAvcLevel(h264Level))
            }
            if (includeLowLatency) {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, maxOf(fps, 30))
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LATENCY, 1)
                }
            }
        }

    private fun resolveAvcLevel(level: String): Int = when (level.trim()) {
        "3.0", "3" -> MediaCodecInfo.CodecProfileLevel.AVCLevel3
        "3.1"      -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
        "3.2"      -> MediaCodecInfo.CodecProfileLevel.AVCLevel32
        "4.0", "4" -> MediaCodecInfo.CodecProfileLevel.AVCLevel4
        "4.1"      -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
        "4.2"      -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
        "5.0", "5" -> MediaCodecInfo.CodecProfileLevel.AVCLevel5
        "5.1"      -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
        else       -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
    }

    private fun selectHardwareEncoder(format: MediaFormat): String? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MIME, true) }) continue
            if (info.isHardwareAccelerated && !info.isSoftwareOnly) return info.name
        }
        return runCatching { list.findEncoderForFormat(format) }.getOrNull()
    }

    private fun selectSoftwareEncoder(format: MediaFormat): String? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val candidates = list.codecInfos.map { info ->
            MediaTekPhone.EncoderCandidate(
                name = info.name,
                isEncoder = info.isEncoder,
                types = info.supportedTypes.toList(),
                isSoftwareOnly = info.isSoftwareOnly,
            )
        }
        return MediaTekPhone.pickSoftwareEncoder(candidates)
            ?: runCatching { list.findEncoderForFormat(format) }.getOrNull()
    }
}
