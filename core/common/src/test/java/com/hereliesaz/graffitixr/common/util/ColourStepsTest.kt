package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColourStepsTest {
    private val red = 0xC00000
    private val blue = 0x0000C0
    private val white = 0xF0F0F0

    @Test
    fun `colours of one lightness are separate coats and transparency is none`() {
        val rgb = intArrayOf(white, white, white, white, red, blue, -1)
        val split = StepMasks.colours(rgb, 8)

        assertEquals(setOf(white, red, blue), split.colours.toSet())
        // Mostly light by area, so light to dark.
        assertEquals(white, split.colours.first())
        assertEquals(StepMasks.NONE, split.labels.last())
        rgb.dropLast(1).forEachIndexed { i, p -> assertEquals(p, split.colours[split.labels[i].toInt()]) }
    }

    @Test
    fun `no more coats than asked for, and the same split every time`() {
        val rgb = IntArray(600) { listOf(white, red, blue, 0x00A000, 0x101010, 0xE0E000)[it % 6] }
        val first = StepMasks.colours(rgb, 3)
        val second = StepMasks.colours(rgb, 3)

        assertEquals(3, first.colours.size)
        assertArrayEquals(first.colours, second.colours)
        assertArrayEquals(first.labels, second.labels)
    }

    @Test
    fun `a grey picture offers no colour`() {
        assertFalse(StepMasks.colourful(intArrayOf(0x101010, 0x808080, 0xF0F0F0, -1)))
        assertTrue(StepMasks.colourful(intArrayOf(red, white)))
    }

    @Test
    fun `smallest first orders by area and renumbers the labels`() {
        val labels = byteArrayOf(0, 0, 0, 1, 2, 2, StepMasks.NONE)
        val order = StepMasks.smallestFirst(StepMasks.areas(labels, 3))

        assertArrayEquals(intArrayOf(1, 2, 0), order)
        assertArrayEquals(byteArrayOf(2, 2, 2, 0, 1, 1, StepMasks.NONE), StepMasks.reorder(labels, order))
    }
}
