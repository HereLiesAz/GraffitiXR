package com.hereliesaz.graffitixr

import android.net.Uri
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.OverlayLayer
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class ReopenRoutePolicyTest {

    private val picture = OverlayLayer(uri = mockk<Uri>())
    private val locked = mapOf(EditorMode.AR.name to ModeAdjustment(isTransformLocked = true))

    @Test
    fun `a locked project reopens in Paint`() {
        val project = GraffitiProject(design = picture, modeAdjustments = locked)
        assertEquals(EditorMode.AR.name, openingRoute(project, standaloneAr = false))
        assertEquals(EditorMode.AR.name, openingRoute(project, standaloneAr = true))
    }

    @Test
    fun `an unlocked, empty or unknown project starts at Picture`() {
        val start = EditorMode.DESIGN.name
        assertEquals(start, openingRoute(null, standaloneAr = false))
        assertEquals(start, openingRoute(GraffitiProject(modeAdjustments = locked), standaloneAr = false))
        assertEquals(start, openingRoute(GraffitiProject(design = picture), standaloneAr = false))
    }

    @Test
    fun `without ARCore a lock on a replaced wall capture does not count`() {
        val project = GraffitiProject(
            design = picture,
            modeAdjustments = locked,
            sphereSlamReferenceUri = mockk<Uri>(),
            sphereSlamAnchorGeneration = 2L,
            sphereSlamPlacementAnchorGeneration = 1L,
        )
        assertEquals(EditorMode.DESIGN.name, openingRoute(project, standaloneAr = true))
        assertEquals(EditorMode.AR.name, openingRoute(project, standaloneAr = false))
    }
}
