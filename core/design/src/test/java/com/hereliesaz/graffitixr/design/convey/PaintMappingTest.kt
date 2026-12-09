package com.hereliesaz.graffitixr.design.convey

import org.junit.Assert.assertEquals
import org.junit.Test

class PaintMappingTest {
    private val eps = 1e-6f

    @Test fun centresAreIdentity() {
        assertEquals(0, PaintMapping.lightToUi(0f))
        assertEquals(0, PaintMapping.contrastToUi(1f))
        assertEquals(0, PaintMapping.colorToUi(1f))
        assertEquals(0f, PaintMapping.lightFromUi(0f), eps)
        assertEquals(1f, PaintMapping.contrastFromUi(0f), eps)
        assertEquals(1f, PaintMapping.colorFromUi(0f), eps)
    }

    @Test fun opacityEndpoints() {
        assertEquals(0, PaintMapping.opacityToUi(0f))
        assertEquals(100, PaintMapping.opacityToUi(1f))
        assertEquals(0f, PaintMapping.opacityFromUi(0f), eps)
        assertEquals(1f, PaintMapping.opacityFromUi(100f), eps)
    }

    @Test fun extremesMapToAppRanges() {
        assertEquals(-1f, PaintMapping.lightFromUi(-100f), eps)
        assertEquals(1f, PaintMapping.lightFromUi(100f), eps)
        assertEquals(0f, PaintMapping.contrastFromUi(-100f), eps)
        assertEquals(2f, PaintMapping.contrastFromUi(100f), eps)
        assertEquals(0f, PaintMapping.colorFromUi(-100f), eps)
        assertEquals(2f, PaintMapping.colorFromUi(100f), eps)
    }

    @Test fun roundTripEveryWholeStep() {
        for (ui in -100..100) {
            assertEquals(ui, PaintMapping.lightToUi(PaintMapping.lightFromUi(ui.toFloat())))
            assertEquals(ui, PaintMapping.contrastToUi(PaintMapping.contrastFromUi(ui.toFloat())))
            assertEquals(ui, PaintMapping.colorToUi(PaintMapping.colorFromUi(ui.toFloat())))
        }
        for (ui in 0..100) {
            assertEquals(ui, PaintMapping.opacityToUi(PaintMapping.opacityFromUi(ui.toFloat())))
        }
    }

    @Test fun outOfRangeInputsClamp() {
        assertEquals(1f, PaintMapping.opacityFromUi(250f), eps)
        assertEquals(0f, PaintMapping.opacityFromUi(-5f), eps)
        assertEquals(1f, PaintMapping.lightFromUi(900f), eps)
        assertEquals(2f, PaintMapping.contrastFromUi(900f), eps)
        assertEquals(0f, PaintMapping.colorFromUi(-900f), eps)
        assertEquals(100, PaintMapping.opacityToUi(3f))
        assertEquals(100, PaintMapping.contrastToUi(9f))
        assertEquals(-100, PaintMapping.colorToUi(-4f))
        assertEquals(-100, PaintMapping.lightToUi(-7f))
    }

    @Test fun nonFiniteFallsBackToCentre() {
        assertEquals(0f, PaintMapping.lightFromUi(Float.NaN), eps)
        assertEquals(1f, PaintMapping.contrastFromUi(Float.NaN), eps)
        assertEquals(0, PaintMapping.colorToUi(Float.NaN))
    }
}
