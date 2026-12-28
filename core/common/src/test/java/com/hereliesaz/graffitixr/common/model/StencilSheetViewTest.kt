package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Test

class StencilSheetViewTest {
    private val sheets = listOf(
        StencilSheetSource("a", "a.png", 0xFF000000L),
        StencilSheetSource("b", "b.png", 0xFF000000L, visible = false),
        StencilSheetSource("c", "c.png", 0xFF000000L),
    )

    @Test
    fun `all shows the visible sheets in paint order`() {
        assertEquals(listOf("a", "c"), sheets.sheetsToShow(null).map { it.name })
    }

    @Test
    fun `one sheet is shown alone, even a switched-off one`() {
        assertEquals(listOf("b"), sheets.sheetsToShow(1).map { it.name })
    }

    @Test
    fun `a sheet that is not there falls back to all`() {
        assertEquals(listOf("a", "c"), sheets.sheetsToShow(7).map { it.name })
    }

    @Test
    fun `the screen shows the whole design when All is chosen`() {
        val design = Layer(id = "d", name = "d")
        assertEquals(design, EditorUiState(design = design).shown(design))
    }
}
