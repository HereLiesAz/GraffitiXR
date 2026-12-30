package com.hereliesaz.graffitixr

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class OffscreenArrowRadiusTest {
    @Test
    fun `a roomy area keeps the full orbit`() {
        assertEquals(150.dp, offscreenArrowRadius(400.dp, 700.dp))
    }

    @Test
    fun `a short area draws the arrow in so it stays below the top HUD`() {
        assertEquals(66.dp, offscreenArrowRadius(800.dp, 220.dp))
    }

    @Test
    fun `no room puts it in the middle`() {
        assertEquals(0.dp, offscreenArrowRadius(800.dp, 40.dp))
    }
}
