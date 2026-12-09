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
}
