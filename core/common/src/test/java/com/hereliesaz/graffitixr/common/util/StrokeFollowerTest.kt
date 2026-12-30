package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class StrokeFollowerTest {
    private val stations = 20
    private val across = StrokeProbes.ACROSS
    private val middle = across / 2
    private val random = Random(7)

    /** A textured wall as the probes see it, station by station. */
    private val wall = FloatArray(stations * across) { 140f + random.nextInt(60) }

    private fun view(
        drawn: IntRange = IntRange.EMPTY,
        light: Float = 1f,
        change: (station: Int, probe: Int, value: Float) -> Float = { _, _, v -> v },
    ) = FloatArray(stations * across) { i ->
        val s = i / across
        val k = i % across
        val paint = if (s in drawn && k == middle) 40f else wall[i]
        change(s, k, paint * light + random.nextInt(5) - 2)
    }

    private fun StrokeFollower.feed(times: Int, reading: () -> FloatArray): Boolean {
        var covered = false
        repeat(times) { covered = add(reading()) || covered }
        return covered
    }

    private fun started() = StrokeFollower(stations).also { assertFalse(it.feed(3) { view() }) }

    @Test
    fun `an untouched wall never advances`() {
        val follower = started()
        assertFalse(follower.feed(40) { view() })
        assertTrue(follower.drawn.none { it })
    }

    @Test
    fun `it fills as the line is drawn and advances when mostly covered`() {
        val follower = started()
        assertFalse(follower.feed(5) { view(drawn = 0..9) })
        assertEquals(10, follower.drawn.count { it })
        assertTrue(follower.drawn.subList(0, 10).all { it })
        assertTrue(follower.feed(5) { view(drawn = 0 until stations) })
    }

    @Test
    fun `one glimpse is not enough`() {
        val follower = started()
        assertFalse(follower.feed(2) { view(drawn = 0 until stations) })
        assertTrue(follower.drawn.none { it })
    }

    @Test
    fun `a change of light is not a line, and a line is still seen under it`() {
        val follower = started()
        assertFalse(follower.feed(20) { view(light = 0.6f) })
        assertTrue(follower.drawn.none { it })
        assertTrue(follower.feed(5) { view(drawn = 0 until stations, light = 1.4f) })
    }

    @Test
    fun `a hand over the stroke does not advance it`() {
        val follower = started()
        assertFalse(follower.feed(20) { view { _, _, _ -> 90f + random.nextInt(40) } })
        assertTrue(follower.drawn.none { it })
    }

    @Test
    fun `something over the line but not the wall beside it does not advance it`() {
        val follower = started()
        assertFalse(follower.feed(20) { view { _, k, v -> if (k in 2..across - 3) v * 0.4f else v } })
    }

    @Test
    fun `a shadow's edge along the stroke does not advance it`() {
        val follower = started()
        assertFalse(follower.feed(20) { view { _, k, v -> if (k <= middle) v * 0.5f else v } })
        assertTrue(follower.drawn.none { it })
    }

    @Test
    fun `a covered line holds what was seen, without advancing`() {
        val follower = started()
        follower.feed(5) { view(drawn = 0 until stations) }
        assertFalse(follower.feed(10) { view { _, _, _ -> 30f } })
        assertEquals(stations, follower.drawn.count { it })
    }

    @Test
    fun `a gap in the middle is not covered`() {
        val follower = started()
        var covered = false
        repeat(8) {
            covered = follower.add(view { s, k, v -> if (k == middle && s !in 8..11) 40f else v }) || covered
        }
        assertFalse(covered)
    }

    @Test
    fun `out of the picture judges nothing`() {
        val follower = StrokeFollower(stations)
        assertFalse(follower.feed(10) { FloatArray(stations * across) { -1f } })
        assertFalse(follower.add(FloatArray(3)))
    }

    @Test
    fun `probes cross the stroke evenly`() {
        val stroke = LineStroke(floatArrayOf(100f, 100f, 500f, 100f))
        val probes = StrokeProbes.of(stroke, 700, 700)
        assertEquals(probes.stations * across * 2, probes.points.size)
        // The middle probe of each station is on the stroke; the others straight across it.
        for (s in 0 until probes.stations) {
            assertEquals(100f, probes.points[(s * across + middle) * 2 + 1], 0.01f)
            assertEquals(probes.points[s * across * 2], probes.points[(s * across + across - 1) * 2], 0.01f)
        }
    }
}
