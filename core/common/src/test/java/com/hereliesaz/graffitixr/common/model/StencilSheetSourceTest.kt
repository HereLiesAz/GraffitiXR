package com.hereliesaz.graffitixr.common.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StencilSheetSourceTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** A stencil saved before per-sheet adjustments existed must load with adjustments that change nothing. */
    @Test
    fun `a sheet saved without adjustments loads neutral`() {
        val sheet = json.decodeFromString<StencilSheetSource>(
            """{"name":"Sheet 1","uri":"file:///a.png","color":4278190080,"visible":true}""",
        )
        assertEquals(1f, sheet.opacity, 0f)
        assertEquals(0f, sheet.brightness, 0f)
        assertEquals(1f, sheet.contrast, 0f)
        assertEquals(1f, sheet.saturation, 0f)
        assertEquals(1f, sheet.colorBalanceR, 0f)
        assertEquals(1f, sheet.colorBalanceG, 0f)
        assertEquals(1f, sheet.colorBalanceB, 0f)
        assertFalse(sheet.inverted)
    }

    @Test
    fun `a sheet's own adjustments survive a round trip`() {
        val sheet = StencilSheetSource("Sheet 2", "file:///b.png", 0xFFE0E0E0L, visible = false, opacity = 0.4f, inverted = true)
        val back = json.decodeFromString<StencilSheetSource>(Json { encodeDefaults = true }.encodeToString(StencilSheetSource.serializer(), sheet))
        assertEquals(sheet, back)
    }
}
