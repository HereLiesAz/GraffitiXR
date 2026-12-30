package com.hereliesaz.graffitixr.common.util

import com.hereliesaz.graffitixr.common.model.StepPlan

/**
 * Fraction of a step mask's opaque design cells that the native painted grid has confirmed.
 *
 * [maskAlpha] is the display-only step mask at the same aspect ratio as the registered design.
 * `grid` is `[columns, rows, flags...]` from native: bit 0 is painted, bit 1 is paper (no paint needed).
 * The caller downsamples the mask to the native grid dimensions, so each alpha sample represents one grid cell.
 * No mask or design bitmap is ever written or sent to native.
 */
object StepCoverage {
    const val DONE_SUGGESTION_THRESHOLD = 0.85f

    fun shouldSuggestDone(fraction: Float?): Boolean =
        fraction != null && fraction.isFinite() && fraction >= DONE_SUGGESTION_THRESHOLD

    /** A mask is usable only when it was rendered for the exact active plan, not just this picture. */
    fun isRenderedForActivePlan(active: StepPlan?, rendered: StepPlan?): Boolean =
        active != null && rendered == active

    fun fraction(maskAlpha: ByteArray, maskWidth: Int, maskHeight: Int, grid: IntArray): Float? {
        if (maskWidth <= 0 || maskHeight <= 0 ||
            maskWidth.toLong() * maskHeight != maskAlpha.size.toLong() || grid.size < 3
        ) return null
        val columns = grid[0]
        val rows = grid[1]
        if (columns <= 0 || rows <= 0 || columns.toLong() * rows != (grid.size - 2).toLong()) return null

        var covered = 0
        var total = 0
        for (row in 0 until rows) {
            val y = (((row + 0.5f) * maskHeight) / rows).toInt().coerceIn(0, maskHeight - 1)
            for (column in 0 until columns) {
                val x = (((column + 0.5f) * maskWidth) / columns).toInt().coerceIn(0, maskWidth - 1)
                val alpha = maskAlpha[y * maskWidth + x].toInt() and 0xFF
                if (alpha == 0) continue
                val flags = grid[2 + row * columns + column]
                if ((flags and 2) != 0) continue // paper matches the bare wall and needs no paint
                total++
                if ((flags and 1) != 0) covered++
            }
        }
        return if (total == 0) null else covered.toFloat() / total
    }
}
