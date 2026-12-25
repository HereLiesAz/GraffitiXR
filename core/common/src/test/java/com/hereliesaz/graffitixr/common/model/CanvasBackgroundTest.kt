package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasBackgroundTest {
    @Test fun `checkerboard is told apart from every colour swatch`() {
        assertTrue(CanvasBackground.isCheckerboard(CanvasBackground.CHECKERBOARD))
        CanvasBackground.GRAYSCALE.forEach { assertFalse(CanvasBackground.isCheckerboard(it)) }
        assertFalse(CanvasBackground.isCheckerboard(0xFF808080.toInt()))
    }

    @Test fun `grayscale is opaque, neutral and ordered dark to light`() {
        CanvasBackground.GRAYSCALE.forEach {
            assertEquals(0xFF, (it ushr 24) and 0xFF)
            val r = (it shr 16) and 0xFF
            assertEquals(r, (it shr 8) and 0xFF)
            assertEquals(r, it and 0xFF)
        }
        CanvasBackground.GRAYSCALE.zipWithNext { darker, lighter ->
            assertTrue((darker and 0xFF) < (lighter and 0xFF))
        }
    }
}
