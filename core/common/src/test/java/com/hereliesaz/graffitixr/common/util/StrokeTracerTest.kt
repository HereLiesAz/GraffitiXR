package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeTracerTest {

    private val side = 200

    private fun ink(vararg rects: IntArray, value: Float = 0.9f) = FloatArray(side * side).also { map ->
        for ((x0, y0, x1, y1) in rects.map { it.toList() }) {
            for (y in y0..y1) for (x in x0..x1) map[y * side + x] = value
        }
    }

    private fun trace(map: FloatArray) = StrokeTracer.trace(map, side, side)

    @Test
    fun `a thick bar is one straight stroke along its middle`() {
        val strokes = trace(ink(intArrayOf(20, 98, 179, 102)))
        assertEquals(1, strokes.size)
        assertTrue(StrokeTracer.length(strokes[0]) in 150f..162f)
        for (i in 1 until strokes[0].size step 2) assertEquals(100f, strokes[0][i], 1f)
    }

    @Test
    fun `a crossing is two strokes carried straight through, not four stubs`() {
        val strokes = trace(ink(intArrayOf(20, 99, 180, 101), intArrayOf(99, 30, 101, 170)))
        assertEquals(2, strokes.size)
        assertTrue(StrokeTracer.length(strokes[0]) > 150f)
        assertTrue(StrokeTracer.length(strokes[1]) > 130f)
    }

    @Test
    fun `specks and short spurs are dropped`() {
        val strokes = trace(
            ink(intArrayOf(20, 100, 180, 100), intArrayOf(60, 97, 60, 99), intArrayOf(150, 30, 152, 30)),
        )
        assertEquals(1, strokes.size)
    }

    @Test
    fun `ends in line across a small gap are one stroke`() {
        val strokes = trace(ink(intArrayOf(20, 100, 99, 100), intArrayOf(101, 100, 180, 100)))
        assertEquals(1, strokes.size)
    }

    @Test
    fun `a ring is one closed stroke`() {
        val ring = FloatArray(side * side) {
            val d = kotlin.math.hypot((it % side - 100).toFloat(), (it / side - 100).toFloat())
            if (d in 58f..62f) 1f else 0f
        }
        val s = trace(ring).single()
        assertEquals(s[0], s[s.size - 2], 0f)
        assertEquals(s[1], s[s.size - 1], 0f)
    }

    @Test
    fun `faint ink counts only when it touches strong ink`() {
        val map = ink(intArrayOf(20, 40, 180, 40), intArrayOf(20, 150, 180, 150), value = 0.3f)
        for (x in 20..60) map[40 * side + x] = 0.9f
        val s = trace(map).single()
        assertTrue(StrokeTracer.length(s) > 150f)
    }

    @Test
    fun `longest first, ties from the top, and the same every time`() {
        val map = ink(intArrayOf(20, 150, 100, 150), intArrayOf(20, 50, 100, 50), intArrayOf(20, 100, 180, 100))
        val strokes = trace(map)
        assertEquals(listOf(100f, 50f, 150f), strokes.map { it[1] })
        trace(map).forEachIndexed { i, again -> assertArrayEquals(strokes[i], again, 0f) }
    }

    @Test
    fun `blank paper has no strokes`() {
        assertTrue(trace(FloatArray(side * side)).isEmpty())
    }

    @Test
    fun `strokes scale from the map to picture pixels`() {
        val art = LineArt.fromMap(listOf(listOf(floatArrayOf(0f, 0f, 9f, 0f))), 10, 5, 100, 100)
        assertArrayEquals(floatArrayOf(5f, 10f, 95f, 10f), art.strokes[0].points, 0.001f)
        assertEquals(90f, art.strokes[0].length, 0.001f)
    }
}
