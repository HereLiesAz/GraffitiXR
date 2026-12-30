package com.hereliesaz.graffitixr.common.util

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Turning a tap into a stroke: screen to picture pixels for each way the picture is shown, then the nearest line. */
object LineHit {

    /**
     * The stroke among [candidates] nearest to ([x], [y]) in picture pixels, or null when none is within a
     * finger's reach of it (a thirtieth of the picture).
     */
    fun nearest(art: LineArt, candidates: Iterable<Int>, x: Float, y: Float): Int? {
        var best: Int? = null
        var bestDistance = max(art.width, art.height) / 30f
        for (i in candidates) {
            val p = art.strokes.getOrNull(i)?.points ?: continue
            for (k in 2 until p.size step 2) {
                val ax = p[k - 2]
                val ay = p[k - 1]
                val dx = p[k] - ax
                val dy = p[k + 1] - ay
                val l2 = dx * dx + dy * dy
                val t = if (l2 > 0f) (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f) else 0f
                val d = hypot(x - ax - t * dx, y - ay - t * dy)
                if (d < bestDistance) {
                    bestDistance = d
                    best = i
                }
            }
        }
        return best
    }

    /**
     * Picture pixel ([x], [y]) as 0..1 across and down the wall texture, which is the box holding the picture
     * turned by [rotationDegrees] (`compositeDesignForAr`).
     */
    fun toTexture(x: Float, y: Float, width: Int, height: Int, rotationDegrees: Float): Pair<Float, Float> {
        val r = Math.toRadians(rotationDegrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        val boxWidth = width * abs(c) + height * abs(s)
        val boxHeight = width * abs(s) + height * abs(c)
        val a = x - width / 2f
        val b = y - height / 2f
        return (c * a - s * b) / boxWidth + 0.5f to (s * a + c * b) / boxHeight + 0.5f
    }

    /** The inverse of [toTexture]. */
    fun fromTexture(u: Float, v: Float, width: Int, height: Int, rotationDegrees: Float): Pair<Float, Float> {
        val r = Math.toRadians(rotationDegrees.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        val px = (u - 0.5f) * (width * abs(c) + height * abs(s))
        val py = (v - 0.5f) * (width * abs(s) + height * abs(c))
        return c * px + s * py + width / 2f to -s * px + c * py + height / 2f
    }

    /**
     * Where screen point ([x], [y]) falls on the picture shown flat (Overlay, Trace, Mockup): fitted into a
     * [viewWidth] x [viewHeight] view, moved, scaled and spun by the layer's own transform and then the
     * mode's, each about the view's centre. Tilt is not undone.
     */
    fun fromScreen(
        x: Float,
        y: Float,
        viewWidth: Float,
        viewHeight: Float,
        width: Int,
        height: Int,
        layer: FlatTransform,
        mode: FlatTransform,
    ): Pair<Float, Float>? {
        val cx = viewWidth / 2
        val cy = viewHeight / 2
        var px = x - cx
        var py = y - cy
        for (t in listOf(mode, layer)) {
            if (t.scale <= 0f) return null
            val r = Math.toRadians(-t.rotationDegrees.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            val a = px - t.dx
            val b = py - t.dy
            px = (c * a - s * b) / t.scale
            py = (s * a + c * b) / t.scale
        }
        val fit = min(viewWidth / width, viewHeight / height)
        if (!(fit > 0f)) return null
        return px / fit + width / 2f to py / fit + height / 2f
    }

    class FlatTransform(val dx: Float, val dy: Float, val scale: Float, val rotationDegrees: Float)

    /**
     * Where a ray through the screen meets the design's plane, as 0..1 across and down the wall texture.
     * [mvp] is the column-major projection * view * model of the quad (corners at ±[halfW], ±[halfH], z 0);
     * ([ndcX], [ndcY]) the tap in normalised device coordinates. Null when the plane is edge on or behind.
     */
    fun onPlane(mvp: FloatArray, halfW: Float, halfH: Float, ndcX: Float, ndcY: Float): Pair<Float, Float>? {
        if (mvp.size != 16 || !(halfW > 0f) || !(halfH > 0f)) return null
        val a = mvp[0] - ndcX * mvp[3]
        val b = mvp[4] - ndcX * mvp[7]
        val c = mvp[1] - ndcY * mvp[3]
        val d = mvp[5] - ndcY * mvp[7]
        val e = ndcX * mvp[15] - mvp[12]
        val f = ndcY * mvp[15] - mvp[13]
        val det = a * d - b * c
        if (abs(det) < 1e-9f) return null
        val x = (e * d - b * f) / det
        val y = (a * f - c * e) / det
        if (mvp[3] * x + mvp[7] * y + mvp[15] <= 0f) return null
        return (x + halfW) / (2 * halfW) to (halfH - y) / (2 * halfH)
    }
}
