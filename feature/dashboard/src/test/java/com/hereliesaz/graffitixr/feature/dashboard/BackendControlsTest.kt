package com.hereliesaz.graffitixr.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class BackendControlsTest {

    @Test
    fun `only the running tracker's controls are shown`() {
        assertEquals(BackendControls(standaloneOnly = false, arCoreDepth = true), backendControls(true, true))
        assertEquals(BackendControls(standaloneOnly = true, arCoreDepth = false), backendControls(true, false))
        assertEquals(BackendControls(standaloneOnly = true, arCoreDepth = false), backendControls(false, false))
        assertEquals(BackendControls(standaloneOnly = true, arCoreDepth = false), backendControls(false, null))
    }
}
