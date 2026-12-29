package com.hereliesaz.graffitixr.feature.ar

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.feature.ar.rendering.PlaneRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The look of the AR guides the artist asked for: a thick hot-pink lasso, hairline plane grids. */
class GuideStyleTest {
    @Test
    fun `the doodle lasso is thick and hot pink`() {
        assertEquals(Color(0xFFFF00C8), LassoColor)
        assertTrue(LassoWidth >= 8.dp)
        assertTrue(LoopWidth >= LassoWidth)
    }

    @Test
    fun `plane grid lines are hairlines`() {
        assertTrue(PlaneRenderer.GRID_LINE_CELLS <= 0.006f)
        assertTrue(PlaneRenderer.GRID_AXIS_METRES <= 0.003f)
    }
}
