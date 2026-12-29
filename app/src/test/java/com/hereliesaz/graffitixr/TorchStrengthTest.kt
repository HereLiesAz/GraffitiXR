package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorchStrengthTest {
    @Test
    fun `brightness is offered only where CameraX drives a lit torch`() {
        assertTrue(torchStrengthApplies(EditorMode.OVERLAY, true, arCoreResolved = true, arCore = true))
        assertTrue(torchStrengthApplies(EditorMode.AR, true, arCoreResolved = true, arCore = false))
        assertFalse(torchStrengthApplies(EditorMode.AR, true, arCoreResolved = true, arCore = true))
        assertFalse(torchStrengthApplies(EditorMode.AR, true, arCoreResolved = false, arCore = false))
        assertFalse(torchStrengthApplies(EditorMode.OVERLAY, false, arCoreResolved = true, arCore = true))
    }
}
