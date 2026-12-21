package com.hereliesaz.graffitixr.common.model

/**
 * The canvas background choices offered in Settings: a run of greys from black to white, and a grey checkerboard.
 * Persisted as an ARGB int like any colour; the checkerboard is the one value with ZERO alpha (a transparent grey),
 * which no colour swatch uses, so it is told apart by [isCheckerboard] and drawn as a pattern, never as a fill.
 */
object CanvasBackground {
    /** The checkerboard's stored value: grey, fully transparent. */
    const val CHECKERBOARD: Int = 0x00808080

    /** Greyscale swatches, black to white. */
    val GRAYSCALE: List<Int> = listOf(
        0xFF000000.toInt(),
        0xFF1A1A1A.toInt(),
        0xFF4D4D4D.toInt(),
        0xFF808080.toInt(),
        0xFFB3B3B3.toInt(),
        0xFFFFFFFF.toInt(),
    )

    /** True when [argb] is the checkerboard choice. */
    fun isCheckerboard(argb: Int): Boolean = (argb ushr 24) == 0 && (argb and 0x00FFFFFF) == (CHECKERBOARD and 0x00FFFFFF)
}
