package com.hereliesaz.graffitixr.feature.ar.rendering

/**
 * The CPU twin of the overlay shader's curtain mask: the horizontal band of the screen the curtain
 * hides, in framebuffer pixels. The shader discards fragments with `lo <= gl_FragCoord.x < hi`.
 */
object CurtainMask {
    /** The "nothing hidden" band; the shader skips the test when `hi <= lo`. */
    val NONE = floatArrayOf(0f, 0f)

    /**
     * The hidden band `[lo, hi)` for a curtain covering [fraction] (0..1) of a [widthPx]-wide surface,
     * pulled from the right edge when [fromRight], else from the left. No curtain gives [NONE].
     */
    fun hiddenRangePx(fromRight: Boolean, fraction: Float, widthPx: Int): FloatArray {
        if (widthPx <= 0 || !(fraction > 0f)) return NONE
        val covered = fraction.coerceIn(0f, 1f) * widthPx
        return if (fromRight) floatArrayOf(widthPx - covered, widthPx.toFloat()) else floatArrayOf(0f, covered)
    }

    fun hides(range: FloatArray, x: Float): Boolean = range[1] > range[0] && x >= range[0] && x < range[1]

    /** The "nothing hidden" box: `[xlo, xhi, ylo, yhi]`. */
    val NONE_BOX = floatArrayOf(0f, 0f, 0f, 0f)

    /**
     * The hidden box `[xlo, xhi, ylo, yhi)` in framebuffer pixels (origin bottom-left, like gl_FragCoord)
     * for a curtain from [edge] covering [fraction] of the surface along its axis. TOP is the high-y end.
     */
    fun hiddenBoxPx(
        edge: com.hereliesaz.graffitixr.common.gesture.CurtainEdge,
        fraction: Float,
        widthPx: Int,
        heightPx: Int,
    ): FloatArray {
        if (widthPx <= 0 || heightPx <= 0 || !(fraction > 0f)) return NONE_BOX
        val f = fraction.coerceIn(0f, 1f)
        val w = widthPx.toFloat()
        val h = heightPx.toFloat()
        return when (edge) {
            com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT -> floatArrayOf(0f, f * w, 0f, h)
            com.hereliesaz.graffitixr.common.gesture.CurtainEdge.RIGHT -> floatArrayOf(w - f * w, w, 0f, h)
            com.hereliesaz.graffitixr.common.gesture.CurtainEdge.TOP -> floatArrayOf(0f, w, h - f * h, h)
            com.hereliesaz.graffitixr.common.gesture.CurtainEdge.BOTTOM -> floatArrayOf(0f, w, 0f, f * h)
        }
    }
}
