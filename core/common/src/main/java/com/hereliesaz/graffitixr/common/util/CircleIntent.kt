package com.hereliesaz.graffitixr.common.util

/**
 * "Circle the Doodle", judging INTENT. [classifyLasso] decides which strokes are circles (open C-shapes and
 * spirals included); this file decides which MARKS a circle meant. Pure Kotlin, JVM-testable. Every
 * threshold of the judgment lives here, so the rules can be tuned in one place. (The older loop-shape
 * constants `LASSO_*` stay beside [classifyLasso].)
 */

/** A mark is kept whole when at least this fraction of its pixel area lies inside the circle. */
const val INTENT_KEEP_INSIDE_FRACTION = 0.5f

/** An open stroke counts as a C-shaped circle when it sweeps at least this many degrees about its own centre. */
const val INTENT_C_MIN_SWEEP_DEG = 280.0

/** ...and its radius about that centre varies by no more than this fraction of the mean (roughly convex). */
const val INTENT_C_MAX_RADIUS_CV = 0.3

/** A stroke winding at least this many degrees (1.5 turns) is a spiral/double lap: the outermost lap is used. */
const val INTENT_SPIRAL_MIN_SWEEP_DEG = 540.0

/** A circle holding no mark is grown by this fraction of the shorter frame side, once, before giving up. */
const val INTENT_LOOSE_MARGIN_FRACTION = 0.12f

/** A circle enclosing more than this fraction of the frame means "take everything": no clipping, no hint. */
const val INTENT_EVERYTHING_AREA_FRACTION = 0.85f

/** A selected mark smaller than this fraction of the median selected mark's area may be a stray speck. */
const val INTENT_STRAY_AREA_FRACTION = 0.1f

/** A stray speck must also lie farther than this fraction of the shorter frame side from every other selected mark. */
const val INTENT_STRAY_FAR_FRACTION = 0.1f

/** What [restrictMaskByIntent] concluded. */
enum class LassoOutcome {
    /** Marks inside the circle were chosen. */
    CHOSEN,
    /** The circle held no mark; it was grown by [INTENT_LOOSE_MARGIN_FRACTION] and then did. */
    CHOSEN_AFTER_GROWING,
    /** The circle covers almost the whole frame: everything is taken (no hint). */
    EVERYTHING,
    /** Not even the grown circle holds a mark: the caller keeps the whole frame and shows the hint. */
    EMPTY,
}

/** The result of judging a circle against a mark mask. [mask] is null for [LassoOutcome.EVERYTHING] and [LassoOutcome.EMPTY]. */
class LassoRestriction(val mask: IntArray?, val outcome: LassoOutcome)

/** 8-connected components of the opaque (alpha > 0) pixels of a mask. [labels] is -1 where there is no mark. */
class MarkComponents(
    val labels: IntArray,
    val count: Int,
    /** Pixel count of each component. */
    val area: IntArray,
    /** Centroid of each component, in pixels. */
    val cx: FloatArray,
    val cy: FloatArray,
)

/** Labels the 8-connected marks of [mask] ([w] × [h], alpha > 0 = mark). */
fun labelMarkComponents(mask: IntArray, w: Int, h: Int): MarkComponents {
    val n = w * h
    val labels = IntArray(n) { -1 }
    val queue = IntArray(n)
    val areas = ArrayList<Int>()
    val sx = ArrayList<Double>()
    val sy = ArrayList<Double>()
    var count = 0
    for (start in 0 until n) {
        if ((mask[start] ushr 24) == 0 || labels[start] != -1) continue
        var head = 0
        var tail = 0
        queue[tail++] = start
        labels[start] = count
        var ax = 0.0
        var ay = 0.0
        while (head < tail) {
            val p = queue[head++]
            val px = p % w
            val py = p / w
            ax += px; ay += py
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = px + dx
                val ny = py + dy
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val q = ny * w + nx
                if ((mask[q] ushr 24) != 0 && labels[q] == -1) { labels[q] = count; queue[tail++] = q }
            }
        }
        areas += tail; sx += ax / tail; sy += ay / tail
        count++
    }
    return MarkComponents(
        labels, count,
        IntArray(count) { areas[it] },
        FloatArray(count) { sx[it].toFloat() },
        FloatArray(count) { sy[it].toFloat() },
    )
}

/**
 * Which components the circle [poly] (normalized) keeps: a component is kept WHOLE when at least
 * [INTENT_KEEP_INSIDE_FRACTION] of its area is inside OR its centroid is inside; otherwise dropped whole.
 */
fun componentsKeptByPolygon(comps: MarkComponents, w: Int, h: Int, poly: FloatArray): BooleanArray {
    val inside = IntArray(w * h) { -0x1000000 } // opaque
    clearOutsidePolygon(inside, w, h, poly)
    val insideCount = IntArray(comps.count)
    for (i in 0 until w * h) {
        val l = comps.labels[i]
        if (l >= 0 && inside[i] != 0) insideCount[l]++
    }
    return BooleanArray(comps.count) { c ->
        insideCount[c] >= INTENT_KEEP_INSIDE_FRACTION * comps.area[c] ||
            pointInPolygon((comps.cx[c] + 0.5f) / w, (comps.cy[c] + 0.5f) / h, poly)
    }
}

/**
 * Drops speck-sized noise from [kept] (in place): a selected component smaller than
 * [INTENT_STRAY_AREA_FRACTION] of the median selected area AND farther than [INTENT_STRAY_FAR_FRACTION] of the
 * shorter side from every other selected component. With fewer than two selected nothing is dropped, and the
 * median component itself never qualifies, so something always remains.
 */
fun dropStrayComponents(comps: MarkComponents, kept: BooleanArray, w: Int, h: Int) {
    val ids = (0 until comps.count).filter { kept[it] }
    if (ids.size < 2) return
    val median = ids.map { comps.area[it] }.sorted()[ids.size / 2]
    val far = INTENT_STRAY_FAR_FRACTION * minOf(w, h)
    val doomed = ids.filter { c ->
        comps.area[c] < INTENT_STRAY_AREA_FRACTION * median &&
            ids.none { o -> o != c && Math.hypot((comps.cx[o] - comps.cx[c]).toDouble(), (comps.cy[o] - comps.cy[c]).toDouble()) <= far }
    }
    for (c in doomed) kept[c] = false
}

/**
 * Grows [poly] (normalized to a [w] × [h] image) uniformly: each vertex moves [marginPx] pixels further from
 * the polygon's centroid. Exact for a circle, a good approximation for a roughly convex loop.
 */
fun growPolygon(poly: FloatArray, w: Int, h: Int, marginPx: Float): FloatArray {
    val c = polygonCentroid(poly)
    val out = FloatArray(poly.size)
    for (i in 0 until poly.size / 2) {
        val dx = (poly[i * 2] - c[0]) * w
        val dy = (poly[i * 2 + 1] - c[1]) * h
        val len = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val k = if (len < 1e-3f) 0f else (len + marginPx) / len
        out[i * 2] = (c[0] + dx * k / w).coerceIn(0f, 1f)
        out[i * 2 + 1] = (c[1] + dy * k / h).coerceIn(0f, 1f)
    }
    return out
}

/**
 * Judges which marks of [mask] ([w] × [h], alpha > 0 = mark) the circle [poly] (normalized to the same image)
 * meant. In order: a loop over [INTENT_EVERYTHING_AREA_FRACTION] of the frame takes everything; otherwise whole
 * marks are kept or dropped ([componentsKeptByPolygon]); a circle holding none is grown once by
 * [INTENT_LOOSE_MARGIN_FRACTION] of the shorter side and retried; stray specks are dropped
 * ([dropStrayComponents]). [mask] is not modified.
 */
fun restrictMaskByIntent(mask: IntArray, w: Int, h: Int, poly: FloatArray): LassoRestriction {
    if (poly.size < 6 || w <= 0 || h <= 0) return LassoRestriction(null, LassoOutcome.EMPTY)
    if (Math.abs(polygonArea(poly)) > INTENT_EVERYTHING_AREA_FRACTION) return LassoRestriction(null, LassoOutcome.EVERYTHING)
    val comps = labelMarkComponents(mask, w, h)
    if (comps.count == 0) return LassoRestriction(null, LassoOutcome.EMPTY)
    var kept = componentsKeptByPolygon(comps, w, h, poly)
    var outcome = LassoOutcome.CHOSEN
    if (kept.none { it }) {
        kept = componentsKeptByPolygon(comps, w, h, growPolygon(poly, w, h, INTENT_LOOSE_MARGIN_FRACTION * minOf(w, h)))
        outcome = LassoOutcome.CHOSEN_AFTER_GROWING
        if (kept.none { it }) return LassoRestriction(null, LassoOutcome.EMPTY)
    }
    dropStrayComponents(comps, kept, w, h)
    val out = IntArray(w * h)
    for (i in 0 until w * h) {
        val l = comps.labels[i]
        if (l >= 0 && kept[l]) out[i] = mask[i]
    }
    return LassoRestriction(out, outcome)
}

// ---- Stroke shape helpers used by classifyLasso ----

/**
 * Signed cumulative angle (radians) the stroke winds about the centre of its bbox, and the index at which
 * its absolute value first reaches [stopAt] (or -1). Used for C-shapes and spirals.
 */
internal fun windingAbout(xs: FloatArray, ys: FloatArray, n: Int, stopAt: Double = Double.MAX_VALUE): Pair<Double, Int> {
    var minX = xs[0]; var maxX = xs[0]; var minY = ys[0]; var maxY = ys[0]
    for (i in 1 until n) {
        minX = minOf(minX, xs[i]); maxX = maxOf(maxX, xs[i])
        minY = minOf(minY, ys[i]); maxY = maxOf(maxY, ys[i])
    }
    val cx = (minX + maxX) / 2.0
    val cy = (minY + maxY) / 2.0
    var cum = 0.0
    var reached = -1
    var prev = Math.atan2(ys[0] - cy, xs[0] - cx)
    for (i in 1 until n) {
        val a = Math.atan2(ys[i] - cy, xs[i] - cx)
        var d = a - prev
        while (d > Math.PI) d -= 2 * Math.PI
        while (d <= -Math.PI) d += 2 * Math.PI
        cum += d
        prev = a
        if (reached < 0 && Math.abs(cum) >= stopAt) reached = i
    }
    return cum to reached
}

/** Radius spread (std / mean) of the stroke about its bbox centre. */
internal fun radiusVariation(xs: FloatArray, ys: FloatArray, n: Int): Double {
    var minX = xs[0]; var maxX = xs[0]; var minY = ys[0]; var maxY = ys[0]
    for (i in 1 until n) {
        minX = minOf(minX, xs[i]); maxX = maxOf(maxX, xs[i])
        minY = minOf(minY, ys[i]); maxY = maxOf(maxY, ys[i])
    }
    val cx = (minX + maxX) / 2.0
    val cy = (minY + maxY) / 2.0
    val r = DoubleArray(n) { Math.hypot(xs[it] - cx, ys[it] - cy) }
    val mean = r.average()
    if (mean < 1e-6) return Double.MAX_VALUE
    return Math.sqrt(r.sumOf { (it - mean) * (it - mean) } / n) / mean
}

/** The whole stroke as a pixel loop when it is a C-shape ([INTENT_C_MIN_SWEEP_DEG], [INTENT_C_MAX_RADIUS_CV]); else null. The chord closes it. */
internal fun openArcLoop(xs: FloatArray, ys: FloatArray, n: Int): FloatArray? {
    val sweep = Math.abs(Math.toDegrees(windingAbout(xs, ys, n).first))
    if (sweep < INTENT_C_MIN_SWEEP_DEG) return null
    if (radiusVariation(xs, ys, n) > INTENT_C_MAX_RADIUS_CV) return null
    return FloatArray(n * 2) { if (it % 2 == 0) xs[it / 2] else ys[it / 2] }
}

/**
 * For a stroke winding at least [INTENT_SPIRAL_MIN_SWEEP_DEG]: its first full lap, or its last (the
 * stroke reversed), whichever encloses more, as a pixel loop closed by its chord. Null otherwise.
 */
internal fun outerLapLoop(xs: FloatArray, ys: FloatArray, n: Int, shortSide: Float): FloatArray? {
    if (Math.abs(windingAbout(xs, ys, n).first) < Math.toRadians(INTENT_SPIRAL_MIN_SWEEP_DEG)) return null
    fun lap(px: FloatArray, py: FloatArray): FloatArray? {
        val e = windingAbout(px, py, n, 2 * Math.PI).second
        if (e < 0) return null
        return FloatArray((e + 1) * 2) { if (it % 2 == 0) px[it / 2] else py[it / 2] }
    }
    val first = lap(xs, ys)
    val last = lap(FloatArray(n) { xs[n - 1 - it] }, FloatArray(n) { ys[n - 1 - it] })
    val a1 = first?.let { loopArea(it, shortSide) } ?: -1.0
    val a2 = last?.let { loopArea(it, shortSide) } ?: -1.0
    return when {
        a1 < 0 && a2 < 0 -> null
        a1 >= a2 -> first
        else -> last
    }
}
