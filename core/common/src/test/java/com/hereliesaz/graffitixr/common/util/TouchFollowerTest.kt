package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchFollowerTest {
    // A 300 px stroke in a 700 px picture: reach is 20 px.
    private fun follower(length: Float = 300f) =
        TouchFollower(LineStroke(floatArrayOf(100f, 100f, 100f + length, 100f)), 700, 700)

    private fun TouchFollower.trace(id: Long, from: Float, to: Float, y: Float = 100f): Boolean {
        var x = from
        while (x < to) {
            touch(id, x, y)
            x += 5f
        }
        touch(id, to, y)
        return lift(id)
    }

    @Test
    fun `a traced stroke is done`() = assertTrue(follower().trace(1, 100f, 400f))

    @Test
    fun `it may be traced in pieces`() {
        val f = follower()
        assertFalse(f.trace(1, 100f, 220f))
        assertTrue(f.trace(2, 220f, 400f))
    }

    @Test
    fun `a contact beside the stroke counts for nothing`() {
        val f = follower()
        assertFalse(f.trace(1, 100f, 400f, y = 200f))
        assertTrue(f.drawn.none { it })
    }

    @Test
    fun `a resting hand does not finish a short stroke`() {
        val f = follower(30f)
        repeat(20) { f.touch(1, 115f + it % 2, 100f) }
        assertFalse(f.lift(1))
    }
}
