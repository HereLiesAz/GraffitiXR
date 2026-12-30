package com.hereliesaz.graffitixr.common.util

import com.hereliesaz.graffitixr.common.model.StepPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepHintTest {
    /** A synthetic grid: 24 x 24 cells, state by (column, row). */
    private fun grid(state: (Int, Int) -> Byte) = ByteArray(24 * 24 + 2) { i ->
        if (i < 2) 24 else state((i - 2) % 24, (i - 2) / 24)
    }

    /** The left half of a square picture. */
    private fun leftHalf(rotation: Float = 0f) = StepHint.cells(24, 24, 480, 480, rotation) { x, _ -> x < 240 }!!

    @Test
    fun `cells follow the picture through its rotation`() {
        val straight = leftHalf()
        assertTrue(straight[0])
        assertFalse(straight[23])
        assertEquals(12 * 24, straight.count { it })
        // Turned a quarter clockwise, the left half is on top.
        val turned = leftHalf(90f)
        assertTrue(turned[0] && turned[23])
        assertFalse(turned[23 * 24])
        assertEquals(12 * 24, turned.count { it })
    }

    @Test
    fun `a grid of another shape is not this picture's`() {
        assertNull(StepHint.cells(24, 12, 480, 480, 0f) { _, _ -> true })
        assertNull(StepHint.cells(12, 24, 480, 480, 0f) { _, _ -> true })
    }

    @Test
    fun `share counts only the coat's cells the engine judges`() {
        val coat = leftHalf()
        // Outside the coat everything is painted; inside, the top three quarters.
        val share = StepHint.share(grid { c, r -> if (c >= 12 || r < 18) StepHint.PAINTED else StepHint.UNPAINTED }, coat)
        assertEquals(0.75f, share!!, 0.001f)
    }

    @Test
    fun `too many cells the engine leaves alone means silence`() {
        val coat = leftHalf()
        // Paper-light: more than a third of the coat is not judged, however painted the rest is.
        assertNull(StepHint.share(grid { _, r -> if (r < 10) StepHint.NOT_JUDGED else StepHint.PAINTED }, coat))
        assertEquals(1f, StepHint.share(grid { _, r -> if (r < 6) StepHint.NOT_JUDGED else StepHint.PAINTED }, coat)!!, 0f)
        assertNull(StepHint.share(ByteArray(10), coat))
        assertNull(StepHint.share(grid { _, _ -> StepHint.PAINTED }, BooleanArray(24 * 24)))
    }

    @Test
    fun `a later coat is judged on its own area, not on what was filled under it`() {
        // Three columns of the picture, one coat each; coat 2's own area is the middle one.
        val labels = ByteArray(480 * 480) { (it % 480 / 160).toByte() }
        val own = StepMasks.mask(labels, 1, coverUnder = false)
        val cells = StepHint.cells(24, 24, 480, 480, 0f) { x, y -> own[y * 480 + x] != 0.toByte() }!!
        assertEquals(8 * 24, cells.count { it })
        // Coat 1 covered everything under it but only its own third reads as painted: coat 2 has not begun.
        val share = StepHint.share(grid { c, _ -> if (c < 8) StepHint.PAINTED else StepHint.UNPAINTED }, cells)
        assertEquals(0f, share!!, 0f)
    }

    @Test
    fun `a coat moves on only after being seen unpainted first`() {
        val watch = StepHint.Watch()
        // Painted on arrival (an undercoat, an earlier session): silence.
        assertFalse(watch.covered("a", 0.95f))
        assertFalse(watch.covered("b", null))
        assertFalse(watch.covered("b", 0.2f))
        assertFalse(watch.covered("b", 0.8f))
        assertTrue(watch.covered("b", 0.85f))
        assertFalse(watch.covered("b", null))
        assertFalse(watch.covered("c", 0.9f))
        // Coming back to a coat that just moved on must not move it on again.
        watch.covered("d", 0.1f)
        assertTrue(watch.covered("d", 0.9f))
        watch.reset()
        assertFalse(watch.covered("d", 0.9f))
    }

    @Test
    fun `a mask cut for another plan is not read`() {
        val active = StepPlan(current = 2, coverUnder = true, picture = "same-picture", on = true)
        assertTrue(StepHint.cutFor(active, active.copy()))
        assertFalse(StepHint.cutFor(active, active.copy(current = 1)))
        assertFalse(StepHint.cutFor(active, null))
        assertFalse(StepHint.cutFor(null, active))
    }

    @Test
    fun `85 percent is covered, just under is not`() {
        val watch = StepHint.Watch()
        watch.covered("a", 0f)
        assertFalse(watch.covered("a", 0.8499f))
        assertFalse(watch.covered("a", Float.NaN))
        assertTrue(watch.covered("a", 0.85f))
    }

    @Test
    fun `paper cells are not counted as unpainted work, and a broken grid is not read`() {
        val coat = leftHalf()
        // One row in four is paper: what is left is all painted.
        assertEquals(1f, StepHint.share(grid { _, r -> if (r % 4 == 0) StepHint.NOT_JUDGED else StepHint.PAINTED }, coat)!!, 0f)
        assertNull(StepHint.share(ByteArray(0), coat))
        assertNull(StepHint.share(byteArrayOf(0, 0), BooleanArray(0)))
    }
}
