package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression for the 2026-12-07 device session: the "PROGRESS n%" pill was aligned BottomEnd, on top of
 * the Adjustments panel's redo button (screenshots 4-10). The bottom band belongs to the thumb-range
 * controls, so the pill must stay in the top band, under RelocStatusBadge.
 */
class ProgressPillPlacementSourceTest {

    private val call by lazy {
        val source = File("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt").readText()
        val start = source.indexOf("PaintingProgressIndicator(\n                                    progress =")
        check(start >= 0) { "PaintingProgressIndicator call site not found in MainActivity.kt" }
        source.substring(start, start + 400)
    }

    @Test
    fun `progress pill is not in the bottom band`() {
        assertFalse("pill would sit on the redo button again", call.contains("Alignment.Bottom"))
    }

    @Test
    fun `progress pill hangs below the status badge`() {
        assertTrue(call.contains("Alignment.TopEnd"))
        assertTrue(call.contains("PROGRESS_PILL_TOP_PADDING"))
    }
}
