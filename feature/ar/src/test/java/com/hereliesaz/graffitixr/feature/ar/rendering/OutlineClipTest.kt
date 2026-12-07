package com.hereliesaz.graffitixr.feature.ar.rendering

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineClipTest {
    private val square = floatArrayOf(0f, 0f, 2f, 0f, 2f, 1f, 0f, 1f)
    private val ell = floatArrayOf(0f, 0f, 2f, 0f, 2f, 1f, 1f, 1f, 1f, 2f, 0f, 2f)

    @Test fun `inside and outside a rectangle`() {
        assertTrue(OutlineClip.contains(square, 1f, 0.5f))
        assertFalse(OutlineClip.contains(square, 3f, 0.5f))
        assertFalse(OutlineClip.contains(square, 1f, -0.1f))
    }

    @Test fun `a concave notch is outside`() {
        assertTrue(OutlineClip.contains(ell, 0.5f, 1.5f))
        assertFalse(OutlineClip.contains(ell, 1.5f, 1.5f))
    }

    @Test fun `fewer than three corners clips nothing`() {
        assertTrue(OutlineClip.contains(floatArrayOf(0f, 0f, 1f, 1f), 9f, 9f))
        assertTrue(OutlineClip.contains(FloatArray(0), 9f, 9f))
    }

    @Test fun `winding order does not matter`() {
        val rev = floatArrayOf(0f, 1f, 2f, 1f, 2f, 0f, 0f, 0f)
        assertTrue(OutlineClip.contains(rev, 1f, 0.5f))
        assertFalse(OutlineClip.contains(rev, 3f, 0.5f))
    }
}
