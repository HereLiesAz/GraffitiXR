package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepMasksTest {
    private val on = 255.toByte()

    private fun labels(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `a mostly dark picture is painted dark to light, a mostly light one light to dark`() {
        val dark = StepMasks.tones(intArrayOf(0, 0, 0, 0, 128, 128, 255), 3)
        assertArrayEquals(intArrayOf(0, 128, 255), dark.tones)
        assertArrayEquals(labels(0, 0, 0, 0, 1, 1, 2), dark.labels)

        val light = StepMasks.tones(intArrayOf(255, 255, 255, 255, 128, 128, 0), 3)
        assertArrayEquals(intArrayOf(255, 128, 0), light.tones)
        assertArrayEquals(labels(0, 0, 0, 0, 1, 1, 2), light.labels)
    }

    @Test
    fun `no more coats than the picture has greys, and transparency belongs to none`() {
        val cut = StepMasks.tones(intArrayOf(-1, 0, 255, -1), 8)
        assertEquals(2, cut.tones.size)
        assertEquals(StepMasks.NONE, cut.labels[0])
        assertEquals(StepMasks.NONE, cut.labels[3])
        assertEquals(0, StepMasks.tones(intArrayOf(-1, -1), 4).tones.size)
    }

    @Test
    fun `the same picture always splits the same way`() {
        val luma = IntArray(1000) { (it * 37) % 256 }
        assertArrayEquals(StepMasks.tones(luma, 5).labels, StepMasks.tones(luma, 5).labels)
    }

    @Test
    fun `cover under fills the coat and everything painted later`() {
        val l = labels(0, 1, 2, -1)
        assertArrayEquals(byteArrayOf(on, on, on, 0), StepMasks.mask(l, 0, true))
        assertArrayEquals(byteArrayOf(0, on, on, 0), StepMasks.mask(l, 1, true))
        assertArrayEquals(byteArrayOf(0, 0, on, 0), StepMasks.mask(l, 2, true))
    }

    @Test
    fun `without cover under every covered pixel is in exactly one mask`() {
        val cut = StepMasks.tones(IntArray(500) { if (it % 9 == 0) -1 else (it * 13) % 256 }, 6)
        val times = IntArray(500)
        for (step in cut.tones.indices) {
            StepMasks.mask(cut.labels, step, false).forEachIndexed { i, v -> if (v == on) times[i]++ }
        }
        times.forEachIndexed { i, n -> assertEquals(if (i % 9 == 0) 0 else 1, n) }
    }

    @Test
    fun `specks join the area round them and large areas stay`() {
        val width = 8
        val picture = ByteArray(64) { if (it % width < 4) 0 else 1 }
        picture[9] = 1
        val clean = StepMasks.dropSpecks(picture, width, 8, 4)
        assertEquals(0.toByte(), clean[9])
        assertArrayEquals(ByteArray(64) { if (it % width < 4) 0 else 1 }, clean)
    }

    @Test
    fun `a speck does not wrap to the next row, and one alone in transparency stays`() {
        val l = labels(
            -1, -1, -1,
            -1, 1, -1,
            -1, -1, -1,
        )
        assertArrayEquals(l, StepMasks.dropSpecks(l, 3, 3, 5))
        val edge = labels(
            0, 0, 1,
            1, 0, 0,
        )
        assertArrayEquals(ByteArray(6), StepMasks.dropSpecks(edge, 3, 2, 2))
    }

    @Test
    fun `smoothing removes a lone pixel and keeps transparency`() {
        val l = labels(
            0, 0, 0,
            0, 1, 0,
            0, 0, -1,
        )
        val out = StepMasks.smooth(l, 3, 3)
        assertEquals(0.toByte(), out[4])
        assertEquals(StepMasks.NONE, out[8])
    }

    @Test
    fun `the speck size follows the width on the wall`() {
        val near = StepMasks.minSpeckArea(1000, 1f)
        val far = StepMasks.minSpeckArea(1000, 4f)
        assertEquals(400, near)
        assertEquals(25, far)
        assertTrue(StepMasks.minSpeckArea(1000, null) > 0)
    }
}
