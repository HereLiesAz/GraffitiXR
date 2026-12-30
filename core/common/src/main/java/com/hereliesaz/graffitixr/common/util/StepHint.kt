package com.hereliesaz.graffitixr.common.util

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * How much of Learning's current coat the engine's painted grid reads as painted, which is what moves
 * on to the next coat. It stays silent, and nothing moves, wherever the grid cannot say.
 *
 * The grid is over the design as registered: the picture rotated by its own rotation, in the box that
 * holds it (`compositeDesignForAr`). Its blob is `[columns, rows, one state per cell]`, row 0 at the top.
 */
object StepHint {
    const val NOT_JUDGED: Byte = 0
    const val UNPAINTED: Byte = 1
    const val PAINTED: Byte = 2

    const val COVERED = 0.85f
    /** A coat must be seen below this first: what was painted before it says nothing about it. */
    const val FRESH = 0.5f
    private const val COLUMNS = 24
    private const val MIN_CELLS = 4
    private const val SAMPLES = 5
    private const val CELL_SHARE = 0.6f

    /**
     * Whether the grid can speak for coat [step]. With Cover under the earlier coats have already painted
     * every later one's area, so only the first coat can be judged.
     */
    fun judgeable(step: Int, coverUnder: Boolean): Boolean = !coverUnder || step == 0

    private fun box(width: Int, height: Int, rotationDegrees: Float): Pair<Float, Float> {
        val r = Math.toRadians(rotationDegrees.toDouble())
        val c = abs(cos(r)).toFloat()
        val s = abs(sin(r)).toFloat()
        return (width * c + height * s) to (width * s + height * c)
    }

    /**
     * Which cells of a [columns] x [rows] grid belong to the coat: mostly inside it, the middle included,
     * as the engine reads a cell's colour there. [inCoat] takes picture coordinates. Null when the grid's
     * shape is not this picture's, so it was built from something else.
     */
    fun cells(
        columns: Int,
        rows: Int,
        width: Int,
        height: Int,
        rotationDegrees: Float,
        inCoat: (Int, Int) -> Boolean,
    ): BooleanArray? {
        if (columns != COLUMNS || rows <= 0 || width <= 0 || height <= 0) return null
        val (boxWidth, boxHeight) = box(width, height, rotationDegrees)
        val expected = (COLUMNS * boxHeight / boxWidth).roundToInt().coerceIn(4, 48)
        if (abs(expected - rows) > 1) return null
        val r = Math.toRadians(rotationDegrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        fun covered(u: Float, v: Float): Boolean {
            val px = (u - 0.5f) * boxWidth
            val py = (v - 0.5f) * boxHeight
            val x = c * px + s * py + width / 2f
            val y = -s * px + c * py + height / 2f
            if (x < 0f || y < 0f || x >= width || y >= height) return false
            return inCoat(x.toInt(), y.toInt())
        }
        return BooleanArray(columns * rows) { i ->
            val col = i % columns
            val row = i / columns
            if (!covered((col + 0.5f) / columns, (row + 0.5f) / rows)) return@BooleanArray false
            var inside = 0
            for (j in 0 until SAMPLES) for (k in 0 until SAMPLES) {
                if (covered((col + (k + 0.5f) / SAMPLES) / columns, (row + (j + 0.5f) / SAMPLES) / rows)) inside++
            }
            inside >= CELL_SHARE * SAMPLES * SAMPLES
        }
    }

    /**
     * The painted share of the coat's cells, or null when it cannot be judged: too few cells, or more than
     * a third of them ones the engine leaves alone (as light as the bare wall, off the outlined surface).
     */
    fun share(grid: ByteArray, coat: BooleanArray): Float? {
        if (grid.size != coat.size + 2) return null
        var total = 0
        var judged = 0
        var painted = 0
        for (i in coat.indices) {
            if (!coat[i]) continue
            total++
            val state = grid[i + 2]
            if (state == NOT_JUDGED) continue
            judged++
            if (state == PAINTED) painted++
        }
        if (judged < MIN_CELLS || judged * 3 < total * 2) return null
        return painted.toFloat() / judged
    }

    /** Turns readings into "covered": only for a coat this run has seen mostly unpainted first. */
    class Watch {
        private var coat: Any? = null
        private var fresh = false

        /** After any change of coat: the next one must be seen unpainted again, even if it was before. */
        fun reset() {
            coat = null
            fresh = false
        }

        /** [key] names the coat being watched; a new one starts again. */
        fun covered(key: Any, share: Float?): Boolean {
            if (key != coat) {
                coat = key
                fresh = false
            }
            if (share == null) return false
            if (share < FRESH) fresh = true
            return fresh && share >= COVERED
        }
    }
}
