package io.github.saltmango.navbeam.dash.video

import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Detects MediaTek SoCs so [DashEncoder] can default to Android's software AVC encoder
 * instead of `c2.mtk.avc.encoder`, which can freeze dash video playback mid-ride.
 *
 * Uses two platform signals and ignores `Build.HARDWARE`/`Build.BOARD` to avoid false positives:
 * 1. `Build.SOC_MANUFACTURER` (API 31+): contains `mediatek` or starts with `mtk`.
 * 2. Any advertised `video/avc` encoder name starting with `c2.mtk.` or `omx.mtk.`
 *    (covers API 29-30 and devices where `SOC_MANUFACTURER` is blank or `unknown`).
 */
internal object MediaTekPhone {
    private val MTK_ENCODER_PREFIXES = listOf("c2.mtk.", "omx.mtk.")
    private val ANDROID_SOFTWARE_PREFIXES = listOf("c2.android.", "omx.google.")

    data class EncoderCandidate(
        val name: String,
        val isEncoder: Boolean,
        val types: List<String>,
        val isSoftwareOnly: Boolean = false,
    )

    val current: Boolean by lazy { runCatching { detectFromPlatform() }.getOrDefault(false) }

    fun isMediaTek(socManufacturer: String?, avcEncoders: Collection<String>): Boolean =
        socNamesMediaTek(socManufacturer) || mediaTekEncoder(avcEncoders)

    fun socNamesMediaTek(socManufacturer: String?): Boolean {
        val soc = socManufacturer?.trim()?.lowercase().orEmpty()
        return "mediatek" in soc || soc.startsWith("mtk")
    }

    fun mediaTekEncoder(avcEncoders: Collection<String>): Boolean =
        avcEncoders.any { name ->
            val lower = name.trim().lowercase()
            MTK_ENCODER_PREFIXES.any { lower.startsWith(it) }
        }

    fun avcEncoderNames(codecs: List<EncoderCandidate>): List<String> =
        codecs
            .filter { it.isEncoder && it.types.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
            .map { it.name }

    fun isAndroidSoftwareEncoder(name: String): Boolean {
        val lower = name.trim().lowercase()
        return ANDROID_SOFTWARE_PREFIXES.any { lower.startsWith(it) }
    }

    /**
     * Picks Android's AOSP software AVC encoder first (`c2.android.` then `OMX.google.`),
     * falling back to any other software-only AVC encoder if no AOSP codec is advertised.
     */
    fun pickSoftwareEncoder(codecs: List<EncoderCandidate>): String? {
        val avcEncoders = codecs.filter {
            it.isEncoder && it.types.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
        }
        val aosp = avcEncoders
            .filter { isAndroidSoftwareEncoder(it.name) }
            .sortedBy { c ->
                val lower = c.name.trim().lowercase()
                ANDROID_SOFTWARE_PREFIXES.indexOfFirst { lower.startsWith(it) }
            }
        return aosp.firstOrNull()?.name
            ?: avcEncoders.firstOrNull { it.isSoftwareOnly }?.name
    }

    private fun detectFromPlatform(): Boolean {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null
        if (socNamesMediaTek(soc)) return true
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.map { info ->
            EncoderCandidate(
                name = info.name,
                isEncoder = info.isEncoder,
                types = info.supportedTypes.toList(),
                isSoftwareOnly = info.isSoftwareOnly,
            )
        }
        return mediaTekEncoder(avcEncoderNames(codecs))
    }
}
