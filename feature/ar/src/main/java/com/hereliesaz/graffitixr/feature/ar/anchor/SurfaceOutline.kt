package com.hereliesaz.graffitixr.feature.ar.anchor

import kotlin.math.abs
import kotlin.math.hypot

/**
 * The artist's outline of the surface being painted (wall or canvas): a closed polygon of corners on
 * the plane the design is drawn on, in that frame's local metres. Pure geometry, no Android/ARCore.
 * Replaces the two-tap Measure: edge lengths and area come from here.
 *
 * Vertices are a flat array `[x0, y0, x1, y1, ...]`. The polygon closes implicitly (last back to first).
 * See tasks/todo.md "Surface outline".
 */
object SurfaceOutline {
    const val MIN_VERTICES = 3

    /** Accepted outline area (m²): a 5 cm square up to a 100 m square, matching Measure's width bounds. */
    const val MIN_AREA_M2 = 0.0025f
    const val MAX_AREA_M2 = 10_000f

    enum class Validity { OK, TOO_FEW, NON_FINITE, SELF_INTERSECTING, AREA_OUT_OF_RANGE }

    fun vertexCount(pts: FloatArray): Int = pts.size / 2

    /** Signed area (m²); positive for counter-clockwise. 0 for fewer than three vertices. */
    fun signedArea(pts: FloatArray): Float {
        val n = vertexCount(pts)
        if (n < MIN_VERTICES) return 0f
        var s = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            s += pts[2 * i].toDouble() * pts[2 * j + 1] - pts[2 * j].toDouble() * pts[2 * i + 1]
        }
        return (s / 2.0).toFloat()
    }

    fun area(pts: FloatArray): Float = abs(signedArea(pts))

    /** Length of edge [i] (vertex i to i + 1, wrapping), or 0 when out of range. */
    fun edgeLength(pts: FloatArray, i: Int): Float {
        val n = vertexCount(pts)
        if (i < 0 || i >= n || n < 2) return 0f
        val j = (i + 1) % n
        return hypot(pts[2 * j] - pts[2 * i], pts[2 * j + 1] - pts[2 * i + 1])
    }

    fun edgeLengths(pts: FloatArray): FloatArray = FloatArray(vertexCount(pts)) { edgeLength(pts, it) }

    fun perimeter(pts: FloatArray): Float = edgeLengths(pts).sum()

    fun longestEdge(pts: FloatArray): Float = edgeLengths(pts).maxOrNull() ?: 0f

    /** Whether (x, y) is inside the polygon (even-odd rule; the boundary counts as inside). */
    fun contains(pts: FloatArray, x: Float, y: Float): Boolean {
        val n = vertexCount(pts)
        if (n < MIN_VERTICES || !x.isFinite() || !y.isFinite()) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val xi = pts[2 * i]; val yi = pts[2 * i + 1]
            val xj = pts[2 * j]; val yj = pts[2 * j + 1]
            if (onSegment(xj, yj, xi, yi, x, y)) return true
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Index of the vertex nearest (x, y) within [maxDist] metres, or null. */
    fun nearestVertex(pts: FloatArray, x: Float, y: Float, maxDist: Float): Int? {
        var best = -1
        var bestD = maxDist
        for (i in 0 until vertexCount(pts)) {
            val d = hypot(pts[2 * i] - x, pts[2 * i + 1] - y)
            if (d <= bestD) { bestD = d; best = i }
        }
        return if (best >= 0) best else null
    }

    /**
     * Whether a tap at (x, y) should close the shape being drawn: at least [MIN_VERTICES] placed and
     * the tap within [closeRadius] metres of the first vertex.
     */
    fun closesAt(pts: FloatArray, x: Float, y: Float, closeRadius: Float): Boolean =
        vertexCount(pts) >= MIN_VERTICES && hypot(pts[0] - x, pts[1] - y) <= closeRadius

    /** Whether the next vertex (x, y) keeps an OPEN polyline simple, i.e. its new edge crosses no earlier edge. */
    fun canExtend(pts: FloatArray, x: Float, y: Float): Boolean {
        val n = vertexCount(pts)
        if (!x.isFinite() || !y.isFinite()) return false
        if (n < 2) return true
        val lx = pts[2 * (n - 1)]; val ly = pts[2 * (n - 1) + 1]
        // The new edge (last -> p) against every earlier edge except the one sharing the last vertex.
        for (i in 0 until n - 2) {
            if (segmentsIntersect(lx, ly, x, y, pts[2 * i], pts[2 * i + 1], pts[2 * i + 2], pts[2 * i + 3])) return false
        }
        return true
    }

    /** Whether the closed polygon is usable: enough corners, finite, simple, and a sane area. */
    fun validate(pts: FloatArray): Validity {
        if (vertexCount(pts) < MIN_VERTICES) return Validity.TOO_FEW
        if (pts.any { !it.isFinite() }) return Validity.NON_FINITE
        val n = vertexCount(pts)
        for (i in 0 until n) {
            val i2 = (i + 1) % n
            for (j in i + 1 until n) {
                val j2 = (j + 1) % n
                if (j == i2 || j2 == i) continue                  // edges that share a vertex
                if (segmentsIntersect(
                        pts[2 * i], pts[2 * i + 1], pts[2 * i2], pts[2 * i2 + 1],
                        pts[2 * j], pts[2 * j + 1], pts[2 * j2], pts[2 * j2 + 1],
                    )
                ) return Validity.SELF_INTERSECTING
            }
        }
        val a = area(pts)
        if (a < MIN_AREA_M2 || a > MAX_AREA_M2) return Validity.AREA_OUT_OF_RANGE
        return Validity.OK
    }

    // -- segment helpers ----------------------------------------------------------------------

    private fun cross(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Double =
        (bx.toDouble() - ax) * (cy - ay) - (by.toDouble() - ay) * (cx - ax)

    private fun onSegment(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Boolean {
        if (abs(cross(ax, ay, bx, by, px, py)) > 1e-9) return false
        return px >= minOf(ax, bx) - 1e-6f && px <= maxOf(ax, bx) + 1e-6f &&
            py >= minOf(ay, by) - 1e-6f && py <= maxOf(ay, by) + 1e-6f
    }

    /** Closed-segment intersection, touching and collinear overlap included. */
    private fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Boolean {
        val d1 = cross(ax, ay, bx, by, cx, cy)
        val d2 = cross(ax, ay, bx, by, dx, dy)
        val d3 = cross(cx, cy, dx, dy, ax, ay)
        val d4 = cross(cx, cy, dx, dy, bx, by)
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true
        return onSegment(ax, ay, bx, by, cx, cy) || onSegment(ax, ay, bx, by, dx, dy) ||
            onSegment(cx, cy, dx, dy, ax, ay) || onSegment(cx, cy, dx, dy, bx, by)
    }
}
