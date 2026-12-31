package com.hereliesaz.graffitixr.feature.ar.rendering

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransientMaskTest {

    @Test
    fun `a wall square to the camera is as deep as it is far`() {
        val point = floatArrayOf(0f, 0f, -3f)
        val normal = floatArrayOf(0f, 0f, 1f)
        assertEquals(3f, TransientMask.wallDepth(point, normal, 0f, 0f), 1e-5f)
        assertEquals(3f, TransientMask.wallDepth(point, normal, 0.4f, -0.3f), 1e-5f)
    }

    @Test
    fun `only what stands clearly in front counts`() {
        assertTrue(TransientMask.inFront(2f, 3f))
        assertFalse(TransientMask.inFront(2.9f, 3f))
        assertFalse(TransientMask.inFront(0f, 3f))
        assertFalse(TransientMask.inFront(2f, 0f))
    }

    @Test
    fun `the mask turns clockwise with the picture`() {
        val mask = byteArrayOf(1, 2, 3, 4, 5, 6) // 3 x 2
        val (quarter, width) = TransientMask.turned(mask, 3, 2, 90)
        assertEquals(2, width)
        assertArrayEquals(byteArrayOf(4, 1, 5, 2, 6, 3), quarter)
        assertArrayEquals(byteArrayOf(6, 5, 4, 3, 2, 1), TransientMask.turned(mask, 3, 2, 180).first)
        assertArrayEquals(byteArrayOf(3, 6, 2, 5, 1, 4), TransientMask.turned(mask, 3, 2, 270).first)
    }
}
