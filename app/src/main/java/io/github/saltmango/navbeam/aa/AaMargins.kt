package io.github.saltmango.navbeam.aa

import kotlin.math.roundToInt

/** Pixel rectangle inside the coded Android Auto frame. */
data class RectPx(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
}

/** Where Android Auto's [sourceW]×[sourceH] picture sits inside a [canvasW]×[canvasH] preview surface (REau CompositorMath.previewViewport). */
fun previewViewport(sourceW: Int, sourceH: Int, canvasW: Int, canvasH: Int): RectPx {
    if (minOf(sourceW, sourceH, canvasW, canvasH) <= 0) return RectPx(0, 0, 0, 0)
    val scale = minOf(canvasW.toDouble() / sourceW, canvasH.toDouble() / sourceH)
    val w = Math.round(sourceW * scale).toInt()
    val h = Math.round(sourceH * scale).toInt()
    return RectPx((canvasW - w) / 2, (canvasH - h) / 2, w, h)
}

/**
 * Margins advertised to Android Auto in the video configuration so content is centered inside
 * the coded 800x480 frame to match the target dash aspect ratio.
 */
data class AaMargins(val marginW: Int, val marginH: Int) {
    val any: Boolean get() = marginW > 0 || marginH > 0

    fun contentRect(codedW: Int, codedH: Int): RectPx {
        val w = (codedW - marginW).coerceIn(1, codedW)
        val h = (codedH - marginH).coerceIn(1, codedH)
        return RectPx((codedW - w) / 2, (codedH - h) / 2, w, h)
    }

    companion object {
        val NONE = AaMargins(0, 0)
        private const val MIN_USABLE = 16

        fun forAspect(codedW: Int, codedH: Int, targetW: Int, targetH: Int): AaMargins {
            if (targetW <= 0 || targetH <= 0) return NONE
            val codedAspect = codedW.toDouble() / codedH
            val targetAspect = targetW.toDouble() / targetH
            return if (codedAspect < targetAspect) {
                val usableH = (codedW * targetH.toDouble() / targetW).roundToInt().coerceIn(MIN_USABLE, codedH)
                AaMargins(0, codedH - usableH)
            } else {
                val usableW = (codedH * targetW.toDouble() / targetH).roundToInt().coerceIn(MIN_USABLE, codedW)
                AaMargins(codedW - usableW, 0)
            }
        }
    }
}
