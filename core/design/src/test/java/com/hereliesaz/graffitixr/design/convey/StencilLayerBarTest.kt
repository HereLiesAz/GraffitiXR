package com.hereliesaz.graffitixr.design.convey

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class StencilLayerBarTest {
    @Test
    fun `the number is whichever of black or white reads against the sheet`() {
        assertEquals(Color.White, swatchNumberColor(0xFF000000L))
        assertEquals(Color.Black, swatchNumberColor(0xFFFFFFFFL))
        assertEquals(Color.Black, swatchNumberColor(0xFFFFFF00L))
        assertEquals(Color.White, swatchNumberColor(0xFF0000FFL))
        assertEquals(Color.Black, swatchNumberColor(0xFF808080L))
    }

    @Test
    fun `a swatch is opaque whatever alpha the sheet stored`() {
        assertEquals(Color(0xFF123456), swatchColor(0x00123456L))
    }
}
