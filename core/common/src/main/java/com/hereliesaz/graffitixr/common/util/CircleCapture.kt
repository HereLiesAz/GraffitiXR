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

/** The end of the stroke must land within this fraction of the bbox diagonal of its start. */
const val LASSO_CLOSE_FRACTION = 0.25f

/** The enclosed area must be at least this fraction of the bbox area (rejects a stroke that doubles back on itself). */
const val LASSO_MIN_AREA_FRACTION = 0.2f

/** The stored polygon is thinned to at most this many vertices. */
const val LASSO_MAX_VERTICES = 64

/**
 * Classifies a finger stroke. [xs]/[ys] are the stroke's points in view pixels of a [viewW] × [viewH]
 * view. Returns the lasso when the stroke has enough extent and roughly closes on its start, else null,
 * which callers treat as a plain tap (the whole frame, the tap point), exactly as before.
 */
fun classifyLasso(xs: FloatArray, ys: FloatArray, viewW: Int, viewH: Int): CircleLasso? {
    val n = minOf(xs.size, ys.size)
    if (n < 3 || viewW <= 0 || viewH <= 0) return null
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (i in 0 until n) {
        if (!xs[i].isFinite() || !ys[i].isFinite()) return null
        if (xs[i] < minX) minX = xs[i]
        if (xs[i] > maxX) maxX = xs[i]
        if (ys[i] < minY) minY = ys[i]
        if (ys[i] > maxY) maxY = ys[i]
    }
    val bw = maxX - minX
    val bh = maxY - minY
    val shortSide = minOf(viewW, viewH).toFloat()
    if (maxOf(bw, bh) < LASSO_MIN_EXTENT_FRACTION * shortSide) return null
    if (minOf(bw, bh) < LASSO_MIN_THIN_EXTENT_FRACTION * shortSide) return null
    val diag = Math.hypot(bw.toDouble(), bh.toDouble()).toFloat()
    val gap = Math.hypot((xs[n - 1] - xs[0]).toDouble(), (ys[n - 1] - ys[0]).toDouble()).toFloat()
    if (gap > LASSO_CLOSE_FRACTION * diag) return null

    // Thin to a bounded vertex count, keeping the first and last points.
    val step = if (n <= LASSO_MAX_VERTICES) 1f else (n - 1).toFloat() / (LASSO_MAX_VERTICES - 1)
    val count = if (n <= LASSO_MAX_VERTICES) n else LASSO_MAX_VERTICES
    val poly = FloatArray(count * 2)
    for (k in 0 until count) {
        val i = if (k == count - 1) n - 1 else (k * step).toInt()
        poly[k * 2] = (xs[i] / viewW).coerceIn(0f, 1f)
        poly[k * 2 + 1] = (ys[i] / viewH).coerceIn(0f, 1f)
    }

    val area = polygonArea(poly)
    val bboxArea = (bw / viewW) * (bh / viewH)
    if (bboxArea <= 0f || Math.abs(area) < LASSO_MIN_AREA_FRACTION * bboxArea) return null
    val c = polygonCentroid(poly)
    return CircleLasso(poly, c[0], c[1])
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
