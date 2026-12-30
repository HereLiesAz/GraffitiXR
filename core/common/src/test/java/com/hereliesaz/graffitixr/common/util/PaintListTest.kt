package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class PaintListTest {
    @Test
    fun `half of a four by five metre picture takes one litre`() {
        assertEquals(1.0, PaintList.volume(0.5f, 4f, 5f, imperial = false), 1e-9)
    }

    @Test
    fun `one gallon covers four hundred square feet`() {
        // 400 sq ft is 37.16 square metres.
        assertEquals(1.0, PaintList.volume(1f, 37.16122f, 1f, imperial = true), 1e-4)
    }

    @Test
    fun `metric amounts round up to ten millilitres or a tenth of a litre`() {
        assertEquals("10 mL", PaintList.format(0.001, false, Locale.US))
        assertEquals("250 mL", PaintList.format(0.25, false, Locale.US))
        assertEquals("1.0 L", PaintList.format(0.999, false, Locale.US))
        assertEquals("2.4 L", PaintList.format(2.31, false, Locale.US))
    }

    @Test
    fun `imperial amounts are fluid ounces, then quarts, then gallons`() {
        assertEquals("13 fl oz", PaintList.format(0.1, true, Locale.US))
        assertEquals("2.0 qt", PaintList.format(0.5, true, Locale.US))
        assertEquals("1.5 gal", PaintList.format(1.5, true, Locale.US))
    }
}
