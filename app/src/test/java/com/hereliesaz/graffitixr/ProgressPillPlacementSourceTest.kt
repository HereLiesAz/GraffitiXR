package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Regression for the 2026-12-07 device session: two pills showed the same paintingProgress, the
 * top-right "n% painted" badge (RelocStatusBadge) and a "PROGRESS n%" bar at BottomEnd that sat on the
 * Adjustments panel's redo button. paintingProgress has one HUD readout: the badge.
 */
class ProgressPillPlacementSourceTest {

    private val source by lazy {
        File("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt").readText()
    }

    @Test
    fun `no second progress indicator duplicates the status badge`() {
        assertEquals(0, Regex("""PaintingProgressIndicator""").findAll(source).count())
    }

    @Test
    fun `status badge is the single readout of paintingProgress`() {
        val readouts = Regex("""matchedPercent\(""").findAll(source).count()
        assertEquals(1, readouts)
    }
}
