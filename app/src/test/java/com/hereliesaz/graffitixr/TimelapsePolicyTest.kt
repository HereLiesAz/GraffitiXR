package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.timelapse.TimelapseResult
import com.hereliesaz.graffitixr.common.timelapse.TimelapseStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelapsePolicyTest {

    private fun offered(
        mode: EditorMode,
        encoder: Boolean = true,
        camera: Boolean = true,
        arCore: Boolean = true,
        resolved: Boolean = true,
        tripod: Boolean = false,
    ) = TimelapsePolicy.isOffered(mode, encoder, camera, resolved, arCore, tripod)

    @Test
    fun `offered in AR and Overlay only`() {
        assertEquals(
            listOf(EditorMode.AR, EditorMode.OVERLAY).toSet(),
            EditorMode.entries.filter { offered(it) }.toSet(),
        )
    }

    @Test
    fun `hidden where it cannot work`() {
        assertFalse(offered(EditorMode.OVERLAY, encoder = false))
        assertFalse(offered(EditorMode.OVERLAY, camera = false))
        assertFalse(offered(EditorMode.AR, arCore = false))
        assertFalse(offered(EditorMode.AR, resolved = false))
        assertFalse(offered(EditorMode.AR, tripod = true))
        assertTrue(offered(EditorMode.OVERLAY, arCore = false))
    }

    @Test
    fun `a mode change ends the session`() {
        assertTrue(TimelapsePolicy.shouldStop("AR", EditorMode.OVERLAY, offered = true))
        assertTrue(TimelapsePolicy.shouldStop("AR", EditorMode.AR, offered = false))
        assertFalse(TimelapsePolicy.shouldStop("AR", EditorMode.AR, offered = true))
        assertFalse(TimelapsePolicy.shouldStop(null, EditorMode.DESIGN, offered = false))
    }

    @Test
    fun `low storage is said, a silent empty stop is not`() {
        assertNotEquals(
            TimelapsePolicy.message(TimelapseResult.Saved(3, TimelapseStop.USER)),
            TimelapsePolicy.message(TimelapseResult.Saved(3, TimelapseStop.LOW_STORAGE)),
        )
        assertNull(TimelapsePolicy.message(TimelapseResult.Empty(TimelapseStop.MODE_CHANGE)))
    }
}
