package com.hereliesaz.graffitixr.feature.ar.anchor

import kotlin.math.abs

/**
 * Corner homography for a four-corner surface outline (x/y pairs in the overlay base frame, in order):
 * the map from the wall's own plane to a flat, true-proportioned rectangle, and the scale that one real
 * measured edge gives. Pure; nothing here reads or writes the project.
 */
object OutlineRectify {
    /** Width (edges 0 and 2, averaged) and height (edges 1 and 3, averaged) in the outline's units, or null unless four corners. */
    fun rectifiedSize(pts: FloatArray): Pair<Float, Float>? {
        if (pts.size != 8) return null
        val w = (SurfaceOutline.edgeLength(pts, 0) + SurfaceOutline.edgeLength(pts, 2)) / 2f
        val h = (SurfaceOutline.edgeLength(pts, 1) + SurfaceOutline.edgeLength(pts, 3)) / 2f
        return if (w > 0f && h > 0f && w.isFinite() && h.isFinite()) w to h else null
    }

    /**
     * The factor that makes edge [edge] [realLength] long: multiply every length (and the rectified size)
     * by it. Null for a missing edge, a zero-length edge, or a real length that is not a positive,
     * finite number between 1 cm and 1 km.
     */
    fun scaleForEdge(pts: FloatArray, edge: Int, realLength: Float): Float? {
        if (edge < 0 || edge >= SurfaceOutline.vertexCount(pts)) return null
        if (!realLength.isFinite() || realLength < 0.01f || realLength > 1000f) return null
        val have = SurfaceOutline.edgeLength(pts, edge)
        return if (have > 1e-6f) realLength / have else null
    }

    /**
     * The 3x3 homography H (row-major) that takes the outline's corners 0..3 to the rectangle corners
     * (0,0), (w,0), (w,h), (0,h): `[u v 1]ᵀ ∝ H [x y 1]ᵀ`. Null for anything but four corners, a
     * degenerate (collinear or repeated) quad, or a non-positive [w] / [h].
     */
    fun homographyToRect(pts: FloatArray, w: Float, h: Float): FloatArray? {
        if (pts.size != 8 || !(w > 0f) || !(h > 0f)) return null
        val dst = doubleArrayOf(0.0, 0.0, w.toDouble(), 0.0, w.toDouble(), h.toDouble(), 0.0, h.toDouble())
        // 8 unknowns (h33 = 1): u = (h11 x + h12 y + h13) / (h31 x + h32 y + 1), likewise v.
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = pts[2 * i].toDouble(); val y = pts[2 * i + 1].toDouble()
            val u = dst[2 * i]; val v = dst[2 * i + 1]
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (col in 0 until 8) {                       // Gauss-Jordan with partial pivoting
            var piv = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-9) return null
            val t = a[col]; a[col] = a[piv]; a[piv] = t
            val d = a[col][col]
            for (c in col until 9) a[col][c] /= d
            for (r in 0 until 8) if (r != col) {
                val f = a[r][col]
                if (f != 0.0) for (c in col until 9) a[r][c] -= f * a[col][c]
            }
        }
        val out = FloatArray(9)
        for (i in 0 until 8) out[i] = a[i][8].toFloat()
        out[8] = 1f
        return if (out.all { it.isFinite() }) out else null
    }

    /** Applies [h] to (x, y); null when the point is on the horizon. */
    fun apply(h: FloatArray, x: Float, y: Float): Pair<Float, Float>? {
        val wd = h[6] * x + h[7] * y + h[8]
        if (abs(wd) < 1e-9f) return null
        return (h[0] * x + h[1] * y + h[2]) / wd to (h[3] * x + h[4] * y + h[5]) / wd
    }
}
