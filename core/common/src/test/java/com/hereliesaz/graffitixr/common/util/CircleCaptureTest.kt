package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Circle the Doodle": stroke classification, polygon maths, coordinate mapping and the empty fallback. */
class CircleCaptureTest {

    private val square = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f)

    private fun circle(cx: Float, cy: Float, r: Float, n: Int = 40, sweep: Double = 2 * Math.PI): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(n) { (cx + r * Math.cos(sweep * it / (n - 1))).toFloat() }
        val ys = FloatArray(n) { (cy + r * Math.sin(sweep * it / (n - 1))).toFloat() }
        return xs to ys
    }

    @Test
    fun `point in polygon, inside outside and concave`() {
        assertTrue(pointInPolygon(0.5f, 0.5f, square))
        assertFalse(pointInPolygon(0.1f, 0.5f, square))
        assertFalse(pointInPolygon(0.5f, 0.9f, square))
        // An L shape: the notch is outside.
        val l = floatArrayOf(0f, 0f, 1f, 0f, 1f, 0.4f, 0.4f, 0.4f, 0.4f, 1f, 0f, 1f)
        assertTrue(pointInPolygon(0.2f, 0.8f, l))
        assertFalse(pointInPolygon(0.8f, 0.8f, l))
        assertFalse(pointInPolygon(0.5f, 0.5f, floatArrayOf(0f, 0f, 1f, 1f))) // fewer than 3 vertices
    }

    @Test
    fun `a full circle is classified and its centroid is the centre`() {
        val (xs, ys) = circle(540f, 960f, 300f)
        val lasso = classifyLasso(xs, ys, 1080, 1920)
        assertNotNull(lasso)
        assertEquals(0.5f, lasso!!.centroidX, 0.02f)
        assertEquals(0.5f, lasso.centroidY, 0.02f)
        assertTrue(lasso.polygon.all { it in 0f..1f })
    }

    @Test
    fun `a nearly closed circle still counts, an open arc does not`() {
        val (cx, cy) = circle(540f, 960f, 300f, sweep = 2 * Math.PI * 0.93)
        assertNotNull(classifyLasso(cx, cy, 1080, 1920))
        val (ax, ay) = circle(540f, 960f, 300f, sweep = Math.PI) // a half circle: ends across the bbox
        assertNull(classifyLasso(ax, ay, 1080, 1920))
    }

    @Test
    fun `a tiny stroke, a line and a doubled-back scribble are not circles`() {
        // Tiny: bbox far below 15% of the shorter side.
        val (tx, ty) = circle(540f, 960f, 40f)
        assertNull(classifyLasso(tx, ty, 1080, 1920))
        // A straight line out and back: closes, but encloses nothing.
        val lx = FloatArray(20) { if (it < 10) 100f + it * 60f else 100f + (19 - it) * 60f }
        val ly = FloatArray(20) { 500f }
        assertNull(classifyLasso(lx, ly, 1080, 1920))
        // Too few points.
        assertNull(classifyLasso(floatArrayOf(1f, 2f), floatArrayOf(1f, 2f), 1080, 1920))
        assertNull(classifyLasso(FloatArray(5), FloatArray(5), 0, 0))
    }

    @Test
    fun `a long stroke is thinned to the vertex cap, keeping the end`() {
        val (xs, ys) = circle(540f, 960f, 300f, n = 1000)
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        assertEquals(LASSO_MAX_VERTICES, lasso.polygon.size / 2)
    }

    @Test
    fun `fill-center mapping crops the long axis of the frame`() {
        // A landscape 400x300 frame on a portrait 300x400 view: scale 4/3, the frame is 533x400, the
        // middle 300 of 533 is visible.
        val c = viewToFrameFillCenter(0.5f, 0.5f, 300, 400, 400, 300)
        assertEquals(0.5f, c[0], 1e-4f); assertEquals(0.5f, c[1], 1e-4f)
        val left = viewToFrameFillCenter(0f, 0.5f, 300, 400, 400, 300)
        assertEquals((533.33f - 300f) / 2f / 533.33f, left[0], 1e-3f)
        assertEquals(0.5f, left[1], 1e-4f)
        val right = viewToFrameFillCenter(1f, 1f, 300, 400, 400, 300)
        assertEquals(1f - left[0], right[0], 1e-3f)
        assertEquals(1f, right[1], 1e-4f)
    }

    @Test
    fun `fill-center is identity when the aspects match`() {
        val p = viewToFrameFillCenter(0.3f, 0.7f, 1080, 1920, 540, 960)
        assertEquals(0.3f, p[0], 1e-4f); assertEquals(0.7f, p[1], 1e-4f)
    }

    @Test
    fun `a polygon maps into a frame with the same crop as a point`() {
        val mapped = mapPolygonToFrame(floatArrayOf(0f, 0f, 1f, 1f), 300, 400, 400, 300)
        val a = viewToFrameFillCenter(0f, 0f, 300, 400, 400, 300)
        val b = viewToFrameFillCenter(1f, 1f, 300, 400, 400, 300)
        assertArrayEquals(floatArrayOf(a[0], a[1], b[0], b[1]), mapped, 1e-6f)
    }

    @Test
    fun `rotating a raw point clockwise matches Matrix postRotate for 0 90 180 270`() {
        // A raw landscape point at (0.25, 0.1): its top-left-ish corner area.
        assertArrayEquals(floatArrayOf(0.25f, 0.1f), rotateNormalizedClockwise(0.25f, 0.1f, 0), 1e-6f)
        // 90 cw: the raw top edge becomes the right edge, the raw left edge becomes the top.
        assertArrayEquals(floatArrayOf(0.9f, 0.25f), rotateNormalizedClockwise(0.25f, 0.1f, 90), 1e-6f)
        assertArrayEquals(floatArrayOf(0.75f, 0.9f), rotateNormalizedClockwise(0.25f, 0.1f, 180), 1e-6f)
        assertArrayEquals(floatArrayOf(0.1f, 0.75f), rotateNormalizedClockwise(0.25f, 0.1f, 270), 1e-6f)
        // Four 90s is the identity; 360 and negatives normalize.
        var p = floatArrayOf(0.3f, 0.6f)
        repeat(4) { p = rotateNormalizedClockwise(p[0], p[1], 90) }
        assertArrayEquals(floatArrayOf(0.3f, 0.6f), p, 1e-6f)
        assertArrayEquals(rotateNormalizedClockwise(0.3f, 0.6f, 270), rotateNormalizedClockwise(0.3f, 0.6f, -90), 1e-6f)
    }

    @Test
    fun `a polygon known in a raw frame lands on the same photo pixels after each rotation`() {
        // A raw 8x4 frame with a mark at raw pixel (6, 1) (centre 6.5, 1.5).
        val rawW = 8; val rawH = 4
        val rx = 6.5f / rawW; val ry = 1.5f / rawH
        for (rot in intArrayOf(0, 90, 180, 270)) {
            val (uw, uh) = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
            val p = rotateNormalizedClockwise(rx, ry, rot)
            val ux = (p[0] * uw).toInt(); val uy = (p[1] * uh).toInt()
            // Same pixel as rotating the pixel grid itself.
            val expected = when (rot) {
                90 -> (rawH - 1 - 1) to 6
                180 -> (rawW - 1 - 6) to (rawH - 1 - 1)
                270 -> 1 to (rawW - 1 - 6)
                else -> 6 to 1
            }
            assertEquals("rot $rot", expected, ux to uy)
        }
    }

    private fun mask(w: Int, h: Int, vararg px: Pair<Int, Int>) = IntArray(w * h).also { m ->
        for ((x, y) in px) m[y * w + x] = 0xFFFF00FF.toInt()
    }

    @Test
    fun `restricting keeps only the marks inside the polygon`() {
        val w = 20; val h = 20
        val m = mask(w, h, 10 to 10, 11 to 10, 2 to 2, 18 to 18)
        val kept = restrictMaskToPolygon(m, w, h, square)!! // 0.2..0.8 of 20 = pixels 4..15
        assertEquals(2, kept.count { (it ushr 24) != 0 })
        assertTrue((kept[10 * w + 10] ushr 24) != 0)
        assertEquals(0, kept[2 * w + 2]); assertEquals(0, kept[18 * w + 18])
        // The original is untouched.
        assertEquals(4, m.count { (it ushr 24) != 0 })
    }

    @Test
    fun `scanline fill agrees with point in polygon at pixel centres`() {
        val w = 30; val h = 24
        val poly = floatArrayOf(0.1f, 0.2f, 0.9f, 0.1f, 0.7f, 0.9f, 0.3f, 0.6f)
        val m = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        clearOutsidePolygon(m, w, h, poly)
        for (y in 0 until h) for (x in 0 until w) {
            val inside = pointInPolygon((x + 0.5f) / w, (y + 0.5f) / h, poly)
            assertEquals("($x,$y)", inside, (m[y * w + x] ushr 24) != 0)
        }
    }

    @Test
    fun `a circle with no marks inside restricts to null so the caller falls back to the whole frame`() {
        val w = 20; val h = 20
        val m = mask(w, h, 1 to 1, 18 to 18)
        assertNull(restrictMaskToPolygon(m, w, h, square))
        // A degenerate polygon also yields null, never an empty mask.
        assertNull(restrictMaskToPolygon(m, w, h, floatArrayOf(0.2f, 0.2f, 0.8f, 0.8f)))
    }

    // ---- Loop detection: tails, overshoot and several loops (view 1080 x 1920) ----

    private fun pts(vararg v: Float): Pair<FloatArray, FloatArray> =
        FloatArray(v.size / 2) { v[it * 2] } to FloatArray(v.size / 2) { v[it * 2 + 1] }

    /** Points of a clockwise-on-screen arc about (540, 960), r = 300, from [fromDeg] to [toDeg], every 5 degrees. */
    private fun arc(fromDeg: Int, toDeg: Int): List<Pair<Float, Float>> =
        (fromDeg..toDeg step 5).map {
            val a = Math.toRadians(it.toDouble())
            (540 + 300 * Math.cos(a)).toFloat() to (960 + 300 * Math.sin(a)).toFloat()
        }

    private fun stroke(points: List<Pair<Float, Float>>) =
        FloatArray(points.size) { points[it].first } to FloatArray(points.size) { points[it].second }

    private fun FloatArray.xAt(i: Int) = this[i * 2]
    private fun FloatArray.yAt(i: Int) = this[i * 2 + 1]

    @Test
    fun `tail at the start and an overshoot crossing it take only the loop`() {
        // Start (250,700) left of the box, across the top edge, round the box, then up through (300,700).
        val (xs, ys) = pts(250f, 700f, 800f, 700f, 800f, 1200f, 300f, 1200f, 300f, 650f)
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        assertEquals(4, lasso.polygon.size / 2)
        // The loop is the 500 x 500 box (300..800, 700..1200): the tails are gone.
        assertEquals(550f / 1080, lasso.centroidX, 0.01f)
        assertEquals(950f / 1920, lasso.centroidY, 0.01f)
        for (i in 0 until 4) {
            assertTrue(lasso.polygon.xAt(i) >= 299f / 1080)
            assertTrue(lasso.polygon.yAt(i) >= 699f / 1920)
        }
    }

    @Test
    fun `an overshoot at the end alone is dropped`() {
        // Starts on the box's corner and ends above it, crossing the start of the top edge.
        val (xs, ys) = pts(300f, 700f, 800f, 700f, 800f, 1200f, 300f, 1200f, 300f, 650f)
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        assertEquals(550f / 1080, lasso.centroidX, 0.01f)
        assertEquals(950f / 1920, lasso.centroidY, 0.01f)
    }

    @Test
    fun `a tail at both ends of a loop that crosses its start tail`() {
        // The user's screenshot: start lower-left, a tail up-right into the circle, a clockwise
        // circle that crosses its own tail, then a short tail leaving outward.
        val pts = ArrayList<Pair<Float, Float>>()
        pts += 150f to 1500f
        pts += 400f to 1100f
        pts += arc(180, 540)
        pts += 160f to 960f
        pts += 100f to 960f
        val (xs, ys) = stroke(pts)
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        assertEquals(0.5f, lasso.centroidX, 0.05f)
        assertEquals(0.5f, lasso.centroidY, 0.05f)
        for (i in 0 until lasso.polygon.size / 2) {
            assertTrue("x ${lasso.polygon.xAt(i)}", lasso.polygon.xAt(i) > 0.2f) // tail starts at x 0.139
            assertTrue("y ${lasso.polygon.yAt(i)}", lasso.polygon.yAt(i) < 0.7f) // tail starts at y 0.78
        }
    }

    @Test
    fun `a figure eight takes the larger loop`() {
        // Big 500 x 500 loop, then a 200 x 200 loop above it.
        val (xs, ys) = pts(
            250f, 700f, 800f, 700f, 800f, 1200f, 300f, 1200f, 300f, 650f,
            350f, 650f, 350f, 400f, 550f, 400f, 550f, 600f, 300f, 600f,
        )
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        assertEquals(950f / 1920, lasso.centroidY, 0.01f)
        for (i in 0 until lasso.polygon.size / 2) assertTrue(lasso.polygon.yAt(i) >= 699f / 1920)
    }

    @Test
    fun `no crossing and a start tail still closes on the nearest earlier point`() {
        val pts = ArrayList<Pair<Float, Float>>()
        pts += 150f to 1500f
        pts += arc(135, 135 + 345) // ends 15 degrees short of where the tail met the circle
        val (xs, ys) = stroke(pts)
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        for (i in 0 until lasso.polygon.size / 2) assertTrue(lasso.polygon.xAt(i) > 0.2f)
        assertEquals(0.5f, lasso.centroidX, 0.05f)
    }

    @Test
    fun `no crossing and open is rejected`() {
        val (xs, ys) = stroke(arc(0, 200))
        assertNull(classifyLasso(xs, ys, 1080, 1920))
    }

    @Test
    fun `a tiny crossing loop is rejected`() {
        val (xs, ys) = pts(200f, 200f, 300f, 200f, 300f, 300f, 200f, 300f, 200f, 150f)
        assertNull(classifyLasso(xs, ys, 1080, 1920))
    }

    @Test
    fun `degenerate and collinear input is rejected`() {
        val (cx, cy) = pts(100f, 100f, 300f, 300f, 500f, 500f, 700f, 700f)
        assertNull(classifyLasso(cx, cy, 1080, 1920))
        assertNull(classifyLasso(FloatArray(10) { 400f }, FloatArray(10) { 400f }, 1080, 1920))
        assertNull(classifyLasso(floatArrayOf(0f, 500f, Float.NaN, 0f), floatArrayOf(0f, 500f, 5f, 0f), 1080, 1920))
    }

    // ---- Intent: whole marks, C-shapes, spirals, loose circles, strays, big loops ----

    private fun bar(m: IntArray, w: Int, x0: Int, x1: Int, y: Int) { for (x in x0..x1) m[y * w + x] = 0xFFFF00FF.toInt() }
    private fun opaque(m: IntArray) = m.count { (it ushr 24) != 0 }

    @Test
    fun `a mark clipped by the circle stays whole when mostly inside`() {
        val w = 40; val h = 40
        val m = IntArray(w * h)
        bar(m, w, 20, 36, 20) // 17 px, inside the square (pixels 8..31) for 12 = 70%
        val r = restrictMaskByIntent(m, w, h, square)
        assertEquals(LassoOutcome.CHOSEN, r.outcome)
        assertEquals(17, opaque(r.mask!!))
    }

    @Test
    fun `a mark mostly outside is dropped whole`() {
        val w = 40; val h = 40
        val m = IntArray(w * h)
        bar(m, w, 14, 18, 20) // inside
        bar(m, w, 28, 39, 30) // 4 of 12 inside, centroid outside
        val r = restrictMaskByIntent(m, w, h, square)
        assertEquals(5, opaque(r.mask!!))
        assertEquals(0, r.mask!![30 * w + 28])
    }

    @Test
    fun `a mark whose centroid is inside is kept whole`() {
        val w = 40; val h = 40
        val m = IntArray(w * h)
        // An L: 20 px long arm inside at the corner... centroid inside the square even if area is split.
        bar(m, w, 24, 39, 20) // 16 px: 8 inside (24..31) = 50% -> kept by area
        assertEquals(16, opaque(restrictMaskByIntent(m, w, h, square).mask!!))
    }

    @Test
    fun `a C-shape is a circle but a short arc is not`() {
        val (cx, cy) = circle(540f, 960f, 300f, n = 60, sweep = Math.toRadians(300.0))
        assertNotNull(classifyLasso(cx, cy, 1080, 1920))
        val (ax, ay) = circle(540f, 960f, 300f, n = 60, sweep = Math.toRadians(250.0))
        assertNull(classifyLasso(ax, ay, 1080, 1920))
    }

    @Test
    fun `a double lap spiral uses the outer lap`() {
        val n = 120
        val xs = FloatArray(n) { val a = 4 * Math.PI * it / (n - 1); (540 + (300 - 150.0 * it / (n - 1)) * Math.cos(a)).toFloat() }
        val ys = FloatArray(n) { val a = 4 * Math.PI * it / (n - 1); (960 + (300 - 150.0 * it / (n - 1)) * Math.sin(a)).toFloat() }
        val lasso = classifyLasso(xs, ys, 1080, 1920)!!
        var minX = 1f
        for (i in 0 until lasso.polygon.size / 2) minX = minOf(minX, lasso.polygon.xAt(i))
        assertTrue("outer lap reaches x ${minX * 1080}", minX * 1080 < 300f) // outer lap passes x≈278; the inner lap only x≈353
        assertEquals(0.5f, lasso.centroidX, 0.06f)
    }

    @Test
    fun `a loose circle is grown once to catch a nearby mark`() {
        val w = 100; val h = 100
        val m = IntArray(w * h)
        bar(m, w, 82, 86, 50) // just right of the square 0.2..0.8 (pixel 80), within 12% of 100 = 12 px
        val r = restrictMaskByIntent(m, w, h, square)
        assertEquals(LassoOutcome.CHOSEN_AFTER_GROWING, r.outcome)
        assertEquals(5, opaque(r.mask!!))
    }

    @Test
    fun `a mark far beyond the margin still falls back to empty`() {
        val w = 100; val h = 100
        val m = IntArray(w * h)
        bar(m, w, 96, 98, 50)
        assertEquals(LassoOutcome.EMPTY, restrictMaskByIntent(m, w, h, square).outcome)
    }

    @Test
    fun `a tiny far stray is dropped when larger marks are selected`() {
        val w = 200; val h = 200
        val m = IntArray(w * h)
        for (y in 80..84) bar(m, w, 80, 120, y) // 205 px, near the centre
        m[(150) * w + 150] = 0xFFFF00FF.toInt() // 1 px speck, inside the circle, 50+ px away
        val kept = restrictMaskByIntent(m, w, h, square).mask!!
        assertEquals(205, opaque(kept))
        assertEquals(0, kept[150 * w + 150])
    }

    @Test
    fun `strays are never the only thing dropped to nothing`() {
        val w = 200; val h = 200
        val m = IntArray(w * h)
        m[100 * w + 100] = 0xFFFF00FF.toInt()
        assertEquals(1, opaque(restrictMaskByIntent(m, w, h, square).mask!!))
    }

    @Test
    fun `a huge loop takes everything with no clipping`() {
        val w = 20; val h = 20
        val m = mask(w, h, 0 to 0, 19 to 19)
        val big = floatArrayOf(0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f)
        val r = restrictMaskByIntent(m, w, h, big)
        assertEquals(LassoOutcome.EVERYTHING, r.outcome)
        assertNull(r.mask)
    }
}
