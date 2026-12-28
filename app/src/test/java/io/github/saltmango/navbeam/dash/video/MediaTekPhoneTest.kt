package io.github.saltmango.navbeam.dash.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTekPhoneTest {

    @Test
    fun socNamesMediaTek_matchesManufacturerCaseInsensitively() {
        assertTrue(MediaTekPhone.socNamesMediaTek("MediaTek"))
        assertTrue(MediaTekPhone.socNamesMediaTek("mediatek"))
        assertTrue(MediaTekPhone.socNamesMediaTek("  MTK  "))
        assertTrue(MediaTekPhone.socNamesMediaTek("mtk6893"))
        assertFalse(MediaTekPhone.socNamesMediaTek("Qualcomm"))
        assertFalse(MediaTekPhone.socNamesMediaTek("Google"))
        assertFalse(MediaTekPhone.socNamesMediaTek("unknown"))
        assertFalse(MediaTekPhone.socNamesMediaTek(""))
        assertFalse(MediaTekPhone.socNamesMediaTek(null))
    }

    @Test
    fun mediaTekEncoder_detectsMtkPrefixesWithoutFalsePositives() {
        assertTrue(MediaTekPhone.mediaTekEncoder(listOf("c2.android.avc.encoder", "c2.mtk.avc.encoder")))
        assertTrue(MediaTekPhone.mediaTekEncoder(listOf("OMX.MTK.VIDEO.ENCODER.AVC")))
        assertFalse(MediaTekPhone.mediaTekEncoder(listOf("c2.qti.avc.encoder", "c2.android.avc.encoder")))
        assertFalse(MediaTekPhone.mediaTekEncoder(emptyList()))
    }

    @Test
    fun isMediaTek_acceptsEitherSocOrEncoderSignal() {
        assertTrue(MediaTekPhone.isMediaTek("MediaTek", emptyList()))
        assertTrue(MediaTekPhone.isMediaTek(null, listOf("c2.mtk.avc.encoder")))
        assertTrue(MediaTekPhone.isMediaTek("unknown", listOf("OMX.mtk.video.encoder.avc")))
        assertFalse(MediaTekPhone.isMediaTek("Qualcomm", listOf("c2.qti.avc.encoder", "c2.android.avc.encoder")))
    }

    @Test
    fun avcEncoderNames_filtersDecodersAndNonAvcCodecs() {
        val codecs = listOf(
            MediaTekPhone.EncoderCandidate("c2.mtk.avc.decoder", isEncoder = false, types = listOf("video/avc")),
            MediaTekPhone.EncoderCandidate("c2.mtk.hevc.encoder", isEncoder = true, types = listOf("video/hevc")),
            MediaTekPhone.EncoderCandidate("c2.mtk.avc.encoder", isEncoder = true, types = listOf("VIDEO/AVC")),
            MediaTekPhone.EncoderCandidate("c2.android.avc.encoder", isEncoder = true, types = listOf("video/avc")),
        )
        assertEquals(listOf("c2.mtk.avc.encoder", "c2.android.avc.encoder"), MediaTekPhone.avcEncoderNames(codecs))
    }

    @Test
    fun pickSoftwareEncoder_prefersAospCodec2ThenOpenMaxThenOtherSoftwareOnly() {
        val all = listOf(
            MediaTekPhone.EncoderCandidate("c2.mtk.avc.encoder", isEncoder = true, types = listOf("video/avc"), isSoftwareOnly = false),
            MediaTekPhone.EncoderCandidate("OMX.vendor.sw.avc", isEncoder = true, types = listOf("video/avc"), isSoftwareOnly = true),
            MediaTekPhone.EncoderCandidate("OMX.google.h264.encoder", isEncoder = true, types = listOf("video/avc"), isSoftwareOnly = true),
            MediaTekPhone.EncoderCandidate("c2.android.avc.encoder", isEncoder = true, types = listOf("video/avc"), isSoftwareOnly = true),
            MediaTekPhone.EncoderCandidate("c2.android.avc.decoder", isEncoder = false, types = listOf("video/avc"), isSoftwareOnly = true),
        )
        assertEquals("c2.android.avc.encoder", MediaTekPhone.pickSoftwareEncoder(all))

        val withoutCodec2 = all.filterNot { it.name == "c2.android.avc.encoder" }
        assertEquals("OMX.google.h264.encoder", MediaTekPhone.pickSoftwareEncoder(withoutCodec2))

        val vendorOnly = withoutCodec2.filterNot { it.name == "OMX.google.h264.encoder" }
        assertEquals("OMX.vendor.sw.avc", MediaTekPhone.pickSoftwareEncoder(vendorOnly))

        val hardwareOnly = listOf(
            MediaTekPhone.EncoderCandidate("c2.mtk.avc.encoder", isEncoder = true, types = listOf("video/avc"), isSoftwareOnly = false),
        )
        assertNull(MediaTekPhone.pickSoftwareEncoder(hardwareOnly))
    }
}
