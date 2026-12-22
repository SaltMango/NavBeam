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
) : EncoderWrapper {
    companion object {
        const val ENCODER_RELEASE_TIMEOUT_MS = 15_000L

        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val I_FRAME_INTERVAL_SEC = 1
        private const val REPEAT_PREVIOUS_FRAME_AFTER_US = 900_000L
        private const val TAG = "DashEncoder"
    }

    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var callbackThread: HandlerThread? = null
    private var callbackHandler: Handler? = null
    var encoderName: String = ""; private set

    /** Surface created via [MediaCodec.createInputSurface] when encoding from OpenGL ES, or null. */
    fun inputSurfaceOrNull(): Surface? = inputSurface

    private var currentBitrate = initialBitrate
    private val bitrateBundle = Bundle(1)
    private val syncBundle = Bundle(1).apply {
        putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    }

    @Volatile private var released = false
    @Volatile private var asyncError: MediaCodec.CodecException? = null
    private var firstFramePtsUs = -1L
    private var lastPtsMs = 0L

    override fun prepare() {
        released = false
        asyncError = null
        firstFramePtsUs = -1L
        lastPtsMs = 0L

        val thread = HandlerThread("DashEncoderCallback").apply { start() }
        val handler = Handler(thread.looper)
        callbackThread = thread
        callbackHandler = handler

        val fullFormat = buildFormat(includeLevel = true, includeLowLatency = true)
        val name = if (forceSoftware) selectSoftwareEncoder(fullFormat) else selectHardwareEncoder(fullFormat)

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
                Log.i(TAG, "Encoder: $encoderName (forcedSoftware=$forceSoftware)")
                created.setCallback(callback, handler)
                created.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = created.createInputSurface()
                created.start()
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
        firstFramePtsUs = -1L
        lastPtsMs = 0L
        currentBitrate = initialBitrate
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
        val c = codec ?: return
        if (bitrate == currentBitrate) return
        currentBitrate = bitrate
        bitrateBundle.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate)
        runCatching {
            c.setParameters(bitrateBundle)
        }.onFailure { Log.w(TAG, "requestBitrate($bitrate) failed: ${it.message}") }
    }

    override fun requestSyncFrame() {
        val c = codec ?: return
        runCatching {
            c.setParameters(syncBundle)
            Log.d(TAG, "IDR sync frame requested")
        }.onFailure { Log.w(TAG, "requestSyncFrame failed: ${it.message}") }
    }

    private fun buildFormat(includeLevel: Boolean, includeLowLatency: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, initialBitrate)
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
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MIME, true) }) continue
            if (info.isSoftwareOnly || info.name.contains("google", ignoreCase = true) || info.name.contains("android", ignoreCase = true)) {
                return info.name
            }
        }
        return runCatching { list.findEncoderForFormat(format) }.getOrNull()
    }
}
