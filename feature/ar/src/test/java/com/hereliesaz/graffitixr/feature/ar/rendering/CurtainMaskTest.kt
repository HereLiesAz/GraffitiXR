package com.hereliesaz.graffitixr.feature.ar.rendering

import com.hereliesaz.graffitixr.common.gesture.CurtainEdge
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurtainMaskTest {
    @Test fun `no curtain hides nothing`() {
        val r = CurtainMask.hiddenRangePx(false, 0f, 1000)
        assertArrayEquals(CurtainMask.NONE, r, 0f)
        assertFalse(CurtainMask.hides(r, 10f))
    }

    @Test fun `left curtain hides from the left edge`() {
        val r = CurtainMask.hiddenRangePx(false, 0.25f, 1000)
        assertArrayEquals(floatArrayOf(0f, 250f), r, 0f)
        assertTrue(CurtainMask.hides(r, 0f))
        assertTrue(CurtainMask.hides(r, 249.9f))
        assertFalse(CurtainMask.hides(r, 250f))
    }

    @Test fun `right curtain hides from the right edge`() {
        val r = CurtainMask.hiddenRangePx(true, 0.25f, 1000)
        assertArrayEquals(floatArrayOf(750f, 1000f), r, 0f)
        assertFalse(CurtainMask.hides(r, 749.9f))
        assertTrue(CurtainMask.hides(r, 750f))
        assertTrue(CurtainMask.hides(r, 999f))
    }

    @Test fun `full and over-full curtain hide the whole width`() {
        assertArrayEquals(floatArrayOf(0f, 1000f), CurtainMask.hiddenRangePx(false, 1f, 1000), 0f)
        assertArrayEquals(floatArrayOf(0f, 1000f), CurtainMask.hiddenRangePx(true, 3f, 1000), 0f)
    }

    @Test fun `degenerate inputs hide nothing`() {
        assertArrayEquals(CurtainMask.NONE, CurtainMask.hiddenRangePx(false, 0.5f, 0), 0f)
        assertArrayEquals(CurtainMask.NONE, CurtainMask.hiddenRangePx(false, Float.NaN, 1000), 0f)
        assertArrayEquals(CurtainMask.NONE, CurtainMask.hiddenRangePx(true, -1f, 1000), 0f)
    }

    @Test fun `box per edge, origin bottom-left`() {
        assertArrayEquals(floatArrayOf(0f, 250f, 0f, 2000f), CurtainMask.hiddenBoxPx(CurtainEdge.LEFT, 0.25f, 1000, 2000), 0f)
        assertArrayEquals(floatArrayOf(750f, 1000f, 0f, 2000f), CurtainMask.hiddenBoxPx(CurtainEdge.RIGHT, 0.25f, 1000, 2000), 0f)
        assertArrayEquals(floatArrayOf(0f, 1000f, 1500f, 2000f), CurtainMask.hiddenBoxPx(CurtainEdge.TOP, 0.25f, 1000, 2000), 0f)
        assertArrayEquals(floatArrayOf(0f, 1000f, 0f, 500f), CurtainMask.hiddenBoxPx(CurtainEdge.BOTTOM, 0.25f, 1000, 2000), 0f)
        assertArrayEquals(CurtainMask.NONE_BOX, CurtainMask.hiddenBoxPx(CurtainEdge.TOP, 0f, 1000, 2000), 0f)
    }
}
