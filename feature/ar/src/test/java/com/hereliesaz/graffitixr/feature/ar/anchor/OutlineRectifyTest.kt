package com.hereliesaz.graffitixr.feature.ar.anchor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OutlineRectifyTest {
    // A 4 x 3 wall seen off-axis: a trapezoid in the base frame.
    private val quad = floatArrayOf(0f, 0f, 4f, 0.5f, 3.5f, 3.2f, 0.3f, 2.8f)

    @Test fun `rectified size averages opposite edges`() {
        val (w, h) = OutlineRectify.rectifiedSize(floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f))!!
        assertEquals(4f, w, 1e-6f); assertEquals(3f, h, 1e-6f)
        assertNull(OutlineRectify.rectifiedSize(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)))
    }

    @Test fun `homography sends each corner to its rectangle corner`() {
        val h = OutlineRectify.homographyToRect(quad, 4f, 3f)
        assertNotNull(h)
        val want = listOf(0f to 0f, 4f to 0f, 4f to 3f, 0f to 3f)
        for (i in 0 until 4) {
            val (u, v) = OutlineRectify.apply(h!!, quad[2 * i], quad[2 * i + 1])!!
            assertEquals(want[i].first, u, 1e-3f); assertEquals(want[i].second, v, 1e-3f)
        }
    }

    @Test fun `the identity quad gives the identity map`() {
        val sq = floatArrayOf(0f, 0f, 2f, 0f, 2f, 2f, 0f, 2f)
        val h = OutlineRectify.homographyToRect(sq, 2f, 2f)!!
        val (u, v) = OutlineRectify.apply(h, 1.25f, 0.5f)!!
        assertEquals(1.25f, u, 1e-4f); assertEquals(0.5f, v, 1e-4f)
    }

    @Test fun `a collinear quad has no homography`() {
        assertNull(OutlineRectify.homographyToRect(floatArrayOf(0f, 0f, 1f, 0f, 2f, 0f, 3f, 0f), 1f, 1f))
        assertNull(OutlineRectify.homographyToRect(quad, 0f, 3f))
    }

    @Test fun `one real edge length gives the scale`() {
        val sq = floatArrayOf(0f, 0f, 2f, 0f, 2f, 2f, 0f, 2f)
        assertEquals(1.5f, OutlineRectify.scaleForEdge(sq, 1, 3f)!!, 1e-6f)
        assertNull(OutlineRectify.scaleForEdge(sq, 4, 3f))
        assertNull(OutlineRectify.scaleForEdge(sq, 0, 0f))
        assertNull(OutlineRectify.scaleForEdge(sq, 0, Float.NaN))
        assertNull(OutlineRectify.scaleForEdge(sq, 0, 5000f))
    }
}
