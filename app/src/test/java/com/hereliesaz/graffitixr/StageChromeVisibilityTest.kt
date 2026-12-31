package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StageChromeVisibilityTest {

    @Test
    fun `adjustments stay visible for an unlocked image`() {
        assertTrue(shouldShowAdjustmentTray(
            hasPicture = true,
            touching = false,
            adjustmentsLocked = false,
            frozen = false,
        ))
    }

    @Test
    fun `adjustments hide during transforms and return afterwards`() {
        assertFalse(shouldShowAdjustmentTray(true, true, false, false))
        assertTrue(shouldShowAdjustmentTray(true, false, false, false))
    }

    @Test
    fun `adjustments hide when the mode is locked or touchscreen is frozen`() {
        assertFalse(shouldShowAdjustmentTray(true, false, true, false))
        assertFalse(shouldShowAdjustmentTray(true, false, false, true))
    }

    @Test
    fun `adjustments require an image`() {
        assertFalse(shouldShowAdjustmentTray(false, false, false, false))
    }

    @Test
    fun `the tray hides while the Doodle or the edges are being pointed out`() {
        assertFalse(shouldShowAdjustmentTray(true, false, false, false, marking = true))
    }
}
