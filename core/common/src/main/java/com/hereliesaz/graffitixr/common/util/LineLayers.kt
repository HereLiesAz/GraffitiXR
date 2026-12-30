package com.hereliesaz.graffitixr.common.util

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/**
 * The two passes of a drawing, in the order they are put on the wall: the construction (the long strokes of
 * the first network's map), then only what the second network adds that is not there yet. Pure; polylines are
 * x0,y0,x1,y1… on maps of one size, and every distance is a share of that size's longer side.
 */
object LineLayers {
    /** A construction stroke is at least this long. */
    private const val STRUCTURAL = 0.08f
    /** Small drawings keep their longest strokes, however short. */
    private const val FEWEST = 12
    /** A later stroke this close to an earlier one is the same line. */
    private const val SAME = 0.012f
    /** A new stretch shorter than this is not worth a stroke of its own. */
    private const val NEW = 0.035f
    /** Covered stretches this short (in samples) do not split a new stroke. */
    private const val BRIDGE = 2

    /** The wireframe: [strokes]' long ones, longest first as they came. */
    fun structural(strokes: List<FloatArray>, longSide: Int): List<FloatArray> {
        val long = strokes.filter { StrokeTracer.length(it) >= STRUCTURAL * longSide }
        return if (long.size >= FEWEST) long else strokes.take(FEWEST)
    }

    /** The stretches of [strokes] that no stroke of [earlier] runs along, longest first. */
    fun additions(strokes: List<FloatArray>, earlier: List<FloatArray>, longSide: Int): List<FloatArray> {
        val near = max(1f, SAME * longSide)
        val step = near / 2
        val cells = HashMap<Long, MutableList<FloatArray>>()
        fun cell(v: Float) = floor(v / near).toInt()
        fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
        for (stroke in earlier) for (p in samples(stroke, step)) {
            cells.getOrPut(key(cell(p[0]), cell(p[1]))) { mutableListOf() }.add(p)
        }
        fun covered(p: FloatArray): Boolean {
            for (x in cell(p[0]) - 1..cell(p[0]) + 1) for (y in cell(p[1]) - 1..cell(p[1]) + 1) {
                if (cells[key(x, y)]?.any { hypot(it[0] - p[0], it[1] - p[1]) <= near } == true) return true
            }
            return false
        }
        val out = ArrayList<FloatArray>()
        for (stroke in strokes) {
            val points = samples(stroke, step)
            val fresh = BooleanArray(points.size) { !covered(points[it]) }
            var start = -1
            var last = -1
            fun close() {
                if (start >= 0 && last > start) {
                    val run = FloatArray((last - start + 1) * 2) { points[start + it / 2][it % 2] }
                    if (StrokeTracer.length(run) >= NEW * longSide) out.add(run)
                }
                start = -1
            }
            for (i in points.indices) {
                if (!fresh[i]) continue
                if (start >= 0 && i - last > BRIDGE + 1) close()
                if (start < 0) start = i
                last = i
            }
            close()
        }
        return out.sortedByDescending { StrokeTracer.length(it) }
    }

    /** Points every [step] or less along [polyline], its own vertices among them. */
    internal fun samples(polyline: FloatArray, step: Float): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        out.add(floatArrayOf(polyline[0], polyline[1]))
        for (i in 2 until polyline.size step 2) {
            val ax = polyline[i - 2]
            val ay = polyline[i - 1]
            val dx = polyline[i] - ax
            val dy = polyline[i + 1] - ay
            val n = max(1, ceil(hypot(dx, dy) / step).toInt())
            for (k in 1..n) out.add(floatArrayOf(ax + dx * k / n, ay + dy * k / n))
        }
        return out
    }
}
