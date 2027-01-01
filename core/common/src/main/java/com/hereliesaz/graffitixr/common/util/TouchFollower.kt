package com.hereliesaz.graffitixr.common.util

import kotlin.math.hypot

/**
 * Follows the artist along one stroke by the touches a locked Trace screen reads through the paper, in
 * picture pixels. A station is drawn once a contact passes over it; the stroke is done when most of it is
 * and the contacts that did it moved along it, so a hand resting on a short stroke counts for nothing.
 * A contact away from the stroke (a palm beside the pencil) is ignored.
 */
class TouchFollower(stroke: LineStroke, width: Int, height: Int) {
    private val points: FloatArray
    private val reach = 2 * StrokeProbes.tolerance(width, height)
    private val done: BooleanArray
    private val last = HashMap<Long, Pair<Float, Float>>()
    private var left = Float.MAX_VALUE
    private var top = Float.MAX_VALUE
    private var right = -Float.MAX_VALUE
    private var bottom = -Float.MAX_VALUE
    private val span: Float

    init {
        val probes = StrokeProbes.of(stroke, width, height)
        val middle = StrokeProbes.ACROSS / 2
        points = FloatArray(probes.stations * 2) {
            probes.points[(it / 2 * StrokeProbes.ACROSS + middle) * 2 + it % 2]
        }
        done = BooleanArray(probes.stations)
        val xs = points.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = points.filterIndexed { i, _ -> i % 2 == 1 }
        span = hypot(xs.max() - xs.min(), ys.max() - ys.min())
    }

    /** Which stations have been touched, first to last along the stroke. */
    val drawn: List<Boolean> get() = done.toList()

    /** Contact [id] is at ([x], [y]). True when that drew something new. */
    fun touch(id: Long, x: Float, y: Float): Boolean {
        val (ax, ay) = last.put(id, x to y) ?: (x to y)
        val dx = x - ax
        val dy = y - ay
        val l2 = dx * dx + dy * dy
        var drew = false
        for (s in done.indices) {
            if (done[s]) continue
            val px = points[s * 2]
            val py = points[s * 2 + 1]
            val t = if (l2 > 0f) (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f) else 0f
            val cx = ax + t * dx
            val cy = ay + t * dy
            if (hypot(px - cx, py - cy) > reach) continue
            done[s] = true
            drew = true
            left = minOf(left, cx)
            right = maxOf(right, cx)
            top = minOf(top, cy)
            bottom = maxOf(bottom, cy)
        }
        return drew
    }

    /** Contact [id] lifted. True once the stroke is done. */
    fun lift(id: Long): Boolean {
        last.remove(id)
        return done.count { it } * 100 >= done.size * COVERED_PERCENT &&
            hypot(right - left, bottom - top) >= span * MOVED
    }

    private companion object {
        const val COVERED_PERCENT = 80
        const val MOVED = 0.4f
    }
}
