package com.hereliesaz.graffitixr.common.util

/**
 * "Circle the Doodle": the capture gesture is a closed lasso drawn with a finger around the Doodle.
 * Everything here is pure (no Android types) so it can be unit-tested on the JVM.
 *
 * Coordinates are normalized `[0, 1]` unless a name says otherwise. A polygon is an interleaved
 * `[x0, y0, x1, y1, ...]` [FloatArray].
 */

/** A circled capture: the polygon (normalized screen coords) and its centroid, the capture "tap". */
class CircleLasso(
    /** Interleaved normalized screen coordinates. */
    val polygon: FloatArray,
    val centroidX: Float,
    val centroidY: Float,
)

/** Minimum size of the stroke's bounding box, as a fraction of the shorter screen side (longer bbox side). */
const val LASSO_MIN_EXTENT_FRACTION = 0.15f

/** The stroke's shorter bbox side must be at least half of [LASSO_MIN_EXTENT_FRACTION]: a line is not a circle. */
const val LASSO_MIN_THIN_EXTENT_FRACTION = LASSO_MIN_EXTENT_FRACTION / 2f

/** With no self-crossing, the end must land within this fraction of the loop's bbox diagonal of its start. */
const val LASSO_CLOSE_FRACTION = 0.25f

/** The enclosed area must be at least this fraction of the bbox area (rejects a stroke that doubles back on itself). */
const val LASSO_MIN_AREA_FRACTION = 0.2f

/** The stored polygon is thinned to at most this many vertices. */
const val LASSO_MAX_VERTICES = 64

/**
 * Classifies a finger stroke by its LOOP. [xs]/[ys] are the stroke's points in view pixels of a
 * [viewW] × [viewH] view. Returns the lasso, or null (callers treat that as a plain tap: the whole
 * frame, the tap point).
 *
 * 1. Every self-intersection of the polyline (segment against segment, on the unthinned stroke) closes a
 *    loop: the crossing point, the path to the crossing's second visit. The tails before and after are
 *    dropped, so a stroke that starts away from the Doodle and overshoots still takes just the circle.
 *    Of several loops (a figure-eight, a re-trace) the largest that passes the thresholds wins.
 * 2. With no usable crossing, the stroke must close: its end must land within [LASSO_CLOSE_FRACTION] of
 *    the loop's bbox diagonal of the earlier path (the start, or, when the start is a stray tail, the
 *    nearest earlier vertex). The largest such closed sub-path wins.
 * 3. Spirals (winding 1.5+ turns) use their outermost lap; open C-shapes (see [INTENT_C_MIN_SWEEP_DEG]) are
 *    closed with the chord. Judging which marks the loop meant is [restrictMaskByIntent].
 * Each loop must have the extent ([LASSO_MIN_EXTENT_FRACTION] / [LASSO_MIN_THIN_EXTENT_FRACTION]) and
 * enclose [LASSO_MIN_AREA_FRACTION] of its own bbox. The returned polygon and centroid come from the loop.
 */
fun classifyLasso(xs: FloatArray, ys: FloatArray, viewW: Int, viewH: Int): CircleLasso? {
    val n = minOf(xs.size, ys.size)
    if (n < 3 || viewW <= 0 || viewH <= 0) return null
    for (i in 0 until n) if (!xs[i].isFinite() || !ys[i].isFinite()) return null
    val shortSide = minOf(viewW, viewH).toFloat()

    var best: FloatArray? = null // interleaved pixel loop
    var bestArea = 0.0

    // 1. Self-intersections.
    for (i in 0 until n - 1) {
        val ax = xs[i].toDouble(); val ay = ys[i].toDouble()
        val bx = xs[i + 1].toDouble(); val by = ys[i + 1].toDouble()
        val rx = bx - ax; val ry = by - ay
        for (j in i + 2 until n - 1) {
            val cx = xs[j].toDouble(); val cy = ys[j].toDouble()
            val sx = xs[j + 1] - cx; val sy = ys[j + 1] - cy
            val den = rx * sy - ry * sx
            if (Math.abs(den) < 1e-9) continue // parallel or collinear
            val t = ((cx - ax) * sy - (cy - ay) * sx) / den
            val u = ((cx - ax) * ry - (cy - ay) * rx) / den
            if (t < 0.0 || t > 1.0 || u < 0.0 || u > 1.0) continue
            val m = j - i + 1 // crossing point + vertices i+1..j
            val loop = FloatArray(m * 2)
            loop[0] = (ax + t * rx).toFloat()
            loop[1] = (ay + t * ry).toFloat()
            for (k in 0 until j - i) {
                loop[(k + 1) * 2] = xs[i + 1 + k]
                loop[(k + 1) * 2 + 1] = ys[i + 1 + k]
            }
            val a = loopArea(loop, shortSide)
            if (a > bestArea) { bestArea = a; best = loop }
        }
    }

    // 1b. A spiral or double lap winds past 1.5 turns: the outermost lap wins over an inner one.
    val outer = outerLapLoop(xs, ys, n, shortSide)
    var spiral = false
    if (outer != null) {
        val a = loopArea(outer, shortSide)
        if (a > bestArea) { bestArea = a; best = outer; spiral = true }
    }

    // 2. No crossing loop: the end closes on an earlier vertex (the start, or past a start tail).
    if (best == null && !spiral) {
        var minX = xs[n - 1]; var maxX = xs[n - 1]; var minY = ys[n - 1]; var maxY = ys[n - 1]
        var sum = 0.0 // shoelace of the open path k..n-1
        for (k in n - 2 downTo 0) {
            minX = minOf(minX, xs[k]); maxX = maxOf(maxX, xs[k])
            minY = minOf(minY, ys[k]); maxY = maxOf(maxY, ys[k])
            sum += xs[k].toDouble() * ys[k + 1] - xs[k + 1].toDouble() * ys[k]
            val diag = Math.hypot((maxX - minX).toDouble(), (maxY - minY).toDouble())
            val gap = Math.hypot((xs[n - 1] - xs[k]).toDouble(), (ys[n - 1] - ys[k]).toDouble())
            if (gap > LASSO_CLOSE_FRACTION * diag) continue
            val area = Math.abs((sum + xs[n - 1].toDouble() * ys[k] - xs[k].toDouble() * ys[n - 1]) / 2.0)
            if (area <= bestArea) continue
            val loop = FloatArray((n - k) * 2)
            for (q in 0 until n - k) { loop[q * 2] = xs[k + q]; loop[q * 2 + 1] = ys[k + q] }
            if (loopArea(loop, shortSide) > 0.0) { bestArea = area; best = loop }
        }
    }

    // 3. Still nothing: a C-shape (sweeps >= 280 degrees, roughly round) is a circle closed by its chord.
    if (best == null) {
        val c = openArcLoop(xs, ys, n)
        if (c != null && loopArea(c, shortSide) > 0.0) best = c
    }
    val loop = best ?: return null

    // Thin to a bounded vertex count, keeping the first and last points; normalize.
    val m = loop.size / 2
    val step = if (m <= LASSO_MAX_VERTICES) 1f else (m - 1).toFloat() / (LASSO_MAX_VERTICES - 1)
    val count = if (m <= LASSO_MAX_VERTICES) m else LASSO_MAX_VERTICES
    val poly = FloatArray(count * 2)
    for (k in 0 until count) {
        val i = if (k == count - 1) m - 1 else (k * step).toInt()
        poly[k * 2] = (loop[i * 2] / viewW).coerceIn(0f, 1f)
        poly[k * 2 + 1] = (loop[i * 2 + 1] / viewH).coerceIn(0f, 1f)
    }
    val c = polygonCentroid(poly)
    return CircleLasso(poly, c[0], c[1])
}

/**
 * The absolute enclosed area (pixels²) of the closed pixel loop, or -1 when its bbox misses the extent
 * thresholds or it encloses less than [LASSO_MIN_AREA_FRACTION] of that bbox.
 */
internal fun loopArea(loop: FloatArray, shortSide: Float): Double {
    val m = loop.size / 2
    if (m < 3) return -1.0
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    var a = 0.0
    for (i in 0 until m) {
        val x = loop[i * 2]; val y = loop[i * 2 + 1]
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
        val j = (i + 1) % m
        a += x.toDouble() * loop[j * 2 + 1] - loop[j * 2].toDouble() * y
    }
    val bw = maxX - minX
    val bh = maxY - minY
    if (maxOf(bw, bh) < LASSO_MIN_EXTENT_FRACTION * shortSide) return -1.0
    if (minOf(bw, bh) < LASSO_MIN_THIN_EXTENT_FRACTION * shortSide) return -1.0
    val area = Math.abs(a / 2.0)
    if (area < LASSO_MIN_AREA_FRACTION * bw.toDouble() * bh) return -1.0
    return area
}

/** Signed shoelace area of [poly] (normalized units squared). */
fun polygonArea(poly: FloatArray): Float {
    val n = poly.size / 2
    var a = 0.0
    for (i in 0 until n) {
        val j = (i + 1) % n
        a += poly[i * 2].toDouble() * poly[j * 2 + 1] - poly[j * 2].toDouble() * poly[i * 2 + 1]
    }
    return (a / 2.0).toFloat()
}

/** Area centroid of [poly]; the vertex mean when the polygon is degenerate. */
fun polygonCentroid(poly: FloatArray): FloatArray {
    val n = poly.size / 2
    if (n == 0) return floatArrayOf(0.5f, 0.5f)
    var a = 0.0
    var cx = 0.0
    var cy = 0.0
    for (i in 0 until n) {
        val j = (i + 1) % n
        val cross = poly[i * 2].toDouble() * poly[j * 2 + 1] - poly[j * 2].toDouble() * poly[i * 2 + 1]
        a += cross
        cx += (poly[i * 2] + poly[j * 2]) * cross
        cy += (poly[i * 2 + 1] + poly[j * 2 + 1]) * cross
    }
    if (Math.abs(a) < 1e-9) {
        var mx = 0.0
        var my = 0.0
        for (i in 0 until n) { mx += poly[i * 2]; my += poly[i * 2 + 1] }
        return floatArrayOf((mx / n).toFloat(), (my / n).toFloat())
    }
    return floatArrayOf((cx / (3.0 * a)).toFloat(), (cy / (3.0 * a)).toFloat())
}

/** Even-odd point-in-polygon test of ([x], [y]) against [poly]. The polygon closes itself. */
fun pointInPolygon(x: Float, y: Float, poly: FloatArray): Boolean {
    val n = poly.size / 2
    if (n < 3) return false
    var inside = false
    var j = n - 1
    for (i in 0 until n) {
        val xi = poly[i * 2]
        val yi = poly[i * 2 + 1]
        val xj = poly[j * 2]
        val yj = poly[j * 2 + 1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

/**
 * Maps a point from a [viewW] × [viewH] view that shows an upright [frameW] × [frameH] frame
 * `FILL_CENTER` (scaled to cover, centre-cropped) to normalized frame coordinates. This is the crop
 * the camera preview applies on both backends. The result is clamped into the frame.
 */
fun viewToFrameFillCenter(
    nx: Float, ny: Float, viewW: Int, viewH: Int, frameW: Int, frameH: Int,
): FloatArray {
    if (viewW <= 0 || viewH <= 0 || frameW <= 0 || frameH <= 0) return floatArrayOf(nx, ny)
    val scale = maxOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
    val shownW = frameW * scale
    val shownH = frameH * scale
    val fx = (nx * viewW + (shownW - viewW) / 2f) / shownW
    val fy = (ny * viewH + (shownH - viewH) / 2f) / shownH
    return floatArrayOf(fx.coerceIn(0f, 1f), fy.coerceIn(0f, 1f))
}

/**
 * Rotates a normalized point of a raw frame clockwise by [degrees] (0, 90, 180 or 270), the way
 * `Matrix.postRotate` turns a raw camera image upright. Used when a polygon is known in raw-frame
 * coordinates; the result is normalized to the rotated frame.
 */
fun rotateNormalizedClockwise(x: Float, y: Float, degrees: Int): FloatArray =
    when (((degrees % 360) + 360) % 360) {
        90 -> floatArrayOf(1f - y, x)
        180 -> floatArrayOf(1f - x, 1f - y)
        270 -> floatArrayOf(y, 1f - x)
        else -> floatArrayOf(x, y)
    }

/**
 * Maps a screen-normalized lasso [polygon] into normalized coordinates of the upright capture photo of
 * [frameW] × [frameH], which the [viewW] × [viewH] camera view shows `FILL_CENTER`. Both backends use
 * this: ARCore's capture bitmap is rotated upright before review, and the standalone review bitmap is
 * upright already.
 */
fun mapPolygonToFrame(polygon: FloatArray, viewW: Int, viewH: Int, frameW: Int, frameH: Int): FloatArray {
    val out = FloatArray(polygon.size)
    for (i in 0 until polygon.size / 2) {
        val p = viewToFrameFillCenter(polygon[i * 2], polygon[i * 2 + 1], viewW, viewH, frameW, frameH)
        out[i * 2] = p[0]
        out[i * 2 + 1] = p[1]
    }
    return out
}

/**
 * Zeroes every pixel of [pixels] ([w] × [h], ARGB) that lies outside [poly] (normalized to the same
 * image) and returns how many pixels with non-zero alpha remain. Scanline fill at pixel centres.
 */
fun clearOutsidePolygon(pixels: IntArray, w: Int, h: Int, poly: FloatArray): Int {
    val n = poly.size / 2
    if (n < 3 || w <= 0 || h <= 0) {
        java.util.Arrays.fill(pixels, 0)
        return 0
    }
    var kept = 0
    val xsCross = FloatArray(n)
    for (y in 0 until h) {
        val fy = (y + 0.5f) / h
        var c = 0
        var j = n - 1
        for (i in 0 until n) {
            val yi = poly[i * 2 + 1]
            val yj = poly[j * 2 + 1]
            if ((yi > fy) != (yj > fy)) {
                val xi = poly[i * 2]
                val xj = poly[j * 2]
                xsCross[c++] = (xj - xi) * (fy - yi) / (yj - yi) + xi
            }
            j = i
        }
        java.util.Arrays.sort(xsCross, 0, c)
        val row = y * w
        var cursor = 0
        var k = 0
        while (k + 1 < c) {
            // A pixel x is inside the span when its centre (x + 0.5) / w lies in [xsCross[k], xsCross[k+1]).
            val start = Math.ceil((xsCross[k] * w - 0.5f).toDouble()).toInt().coerceIn(0, w)
            val end = Math.ceil((xsCross[k + 1] * w - 0.5f).toDouble()).toInt().coerceIn(0, w)
            if (start > cursor) java.util.Arrays.fill(pixels, row + cursor, row + start, 0)
            for (x in maxOf(start, cursor) until end) if ((pixels[row + x] ushr 24) != 0) kept++
            cursor = maxOf(cursor, end)
            k += 2
        }
        if (cursor < w) java.util.Arrays.fill(pixels, row + cursor, row + w, 0)
    }
    return kept
}

/**
 * Restricts a mask to a circle. Returns a copy of [mask] ([w] × [h], alpha > 0 = keep) with everything
 * outside [poly] cleared, or null when no mask pixel lies inside, so callers can fall back to the whole
 * frame rather than hand back an empty mask. [mask] is not modified.
 */
fun restrictMaskToPolygon(mask: IntArray, w: Int, h: Int, poly: FloatArray): IntArray? {
    val copy = mask.copyOf()
    return if (clearOutsidePolygon(copy, w, h, poly) > 0) copy else null
}
