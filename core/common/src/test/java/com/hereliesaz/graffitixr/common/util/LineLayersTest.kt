package com.hereliesaz.graffitixr.common.util

import com.hereliesaz.graffitixr.common.model.LineWire
import com.hereliesaz.graffitixr.common.model.StepPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LineLayersTest {
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float) = floatArrayOf(x0, y0, x1, y1)

    @Test
    fun `the wireframe is the long strokes`() {
        val long = List(20) { line(0f, it * 20f, 300f, it * 20f) }
        assertEquals(long.size, LineLayers.structural(long + listOf(line(0f, 0f, 5f, 0f)), 512).size)
        // A small drawing keeps what it has.
        assertEquals(1, LineLayers.structural(listOf(line(0f, 0f, 5f, 0f)), 512).size)
    }

    @Test
    fun `what the first pass has is not drawn again`() {
        val first = listOf(line(0f, 100f, 400f, 100f))
        val traced = listOf(line(0f, 103f, 400f, 103f), line(200f, 100f, 200f, 300f), line(10f, 101f, 30f, 101f))
        val added = LineLayers.additions(traced, first, 512)
        assertEquals(1, added.size)
        // Only the part that leaves the earlier line.
        assertTrue(added[0][1] > 100f)
        assertEquals(300f, added[0][added[0].size - 1], 4f)
    }

    @Test
    fun `strokes are numbered pass by pass`() {
        val art = LineArt.fromMap(listOf(listOf(line(0f, 0f, 9f, 0f)), listOf(line(0f, 4f, 9f, 4f))), 10, 10, 100, 100)
        assertEquals(listOf(0, 1), art.strokes.map { it.pass })
        assertEquals(2, art.passes)
        val first = LineArt.fromMap(listOf(listOf(line(0f, 0f, 9f, 0f))), 10, 10, 100, 100)
        // A pass added at the end keeps progress; a different first pass does not.
        assertTrue(art.continues(first.key))
        assertTrue(art.continues(art.key))
        assertFalse(first.continues(art.key))
        assertFalse(art.continues(""))
    }

    @Test
    fun `part of a stroke`() {
        val part = LineStroke(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f)).part(0.25f, 0.75f)
        assertEquals(listOf(5f, 0f, 10f, 0f, 10f, 5f), part.points.toList())
    }

    @Test
    fun `line progress`() {
        var plan = StepPlan(lineKey = "a")
        plan = plan.lineCovered(3)
        assertEquals(1, plan.line)
        plan = plan.lineTo(0, 3)
        assertEquals(setOf<Int>(), plan.lineDone)
        plan = plan.lineCovered(3)
        assertEquals(1, plan.line)
        assertEquals(setOf(0), plan.lineDone)
        plan = plan.lineCovered(3).lineCovered(3)
        // The whole drawing, then nothing more.
        assertEquals(3, plan.line)
        assertEquals(plan, plan.lineCovered(3))
        plan = plan.lineBack()
        assertEquals(2, plan.line)
        assertEquals(setOf(0, 1), plan.lineDone)
        assertEquals(0, plan.forLines("b", same = false).line)
        assertEquals(2, plan.forLines("a;x", same = true).line)
    }

    @Test
    fun `strokes cross the link as geometry`() {
        val art = LineArt(200, 100, listOf(LineStroke(floatArrayOf(0f, 0f, 200f, 100f), 0), LineStroke(floatArrayOf(10f, 20f, 30f, 40f), 1)))
        val op = LineWire.encode(art)!!
        assertTrue(LineWire.plausible(op))
        val got = LineWire.decode(op, 400, 200)
        assertEquals(listOf(0, 1), got.strokes.map { it.pass })
        assertEquals(400f, got.strokes[0].points[2], 0.1f)
        assertEquals(80f, got.strokes[1].points[3], 0.1f)
        assertFalse(LineWire.plausible(op.copy(passes = listOf(0))))
        assertFalse(LineWire.plausible(op.copy(strokes = listOf(listOf(1, 2), listOf(1, 2, 3, 4)))))
    }

    @Test
    fun `a tap finds the nearest line, through the picture's turn`() {
        val art = LineArt(300, 200, listOf(LineStroke(floatArrayOf(0f, 50f, 300f, 50f)), LineStroke(floatArrayOf(0f, 150f, 300f, 150f))))
        assertEquals(1, LineHit.nearest(art, art.strokes.indices, 100f, 145f))
        assertNull(LineHit.nearest(art, art.strokes.indices, 100f, 100f))
        for (degrees in listOf(0f, 30f, 90f, 200f)) {
            val (u, v) = LineHit.toTexture(40f, 60f, 300, 200, degrees)
            val (x, y) = LineHit.fromTexture(u, v, 300, 200, degrees)
            assertEquals(40f, x, 0.01f)
            assertEquals(60f, y, 0.01f)
        }
        val (x, y) = LineHit.fromScreen(
            500f, 500f, 1000f, 1000f, 100, 100,
            LineHit.FlatTransform(0f, 0f, 1f, 0f), LineHit.FlatTransform(0f, 0f, 2f, 90f),
        )!!
        assertEquals(50f, x, 0.01f)
        assertEquals(50f, y, 0.01f)
    }

    @Test
    fun `a ray meets the design where the quad is drawn`() {
        // The quad one unit down -z, turned about y, seen with a 90 degree lens.
        val a = Math.toRadians(30.0)
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        // projection (x, y, z, -z) of model (c x, y, -s x - 1), column major.
        val mvp = floatArrayOf(c, 0f, s, s, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f)
        val x = 0.2f
        val y = 0.1f
        val w = s * x + 1f
        val (u, v) = LineHit.onPlane(mvp, 0.5f, 0.5f, c * x / w, y / w)!!
        assertEquals(0.7f, u, 0.001f)
        assertEquals(0.4f, v, 0.001f)
    }
}
