package com.hereliesaz.graffitixr.feature.ar

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCameraHostTest {
    @Test
    fun `shared camera is off whenever dual-lens depth is on`() {
        for (safe in listOf(false, true)) for (failed in listOf(false, true)) {
            assertFalse(SharedCameraHost.wanted(dualLensDepth = true, safeMode = safe, failedBefore = failed, enabled = true))
        }
    }

    @Test
    fun `safe mode and an earlier failure fall back to plain ARCore`() {
        assertTrue(SharedCameraHost.wanted(dualLensDepth = false, safeMode = false, failedBefore = false, enabled = true))
        assertFalse(SharedCameraHost.wanted(dualLensDepth = false, safeMode = true, failedBefore = false, enabled = true))
        assertFalse(SharedCameraHost.wanted(dualLensDepth = false, safeMode = false, failedBefore = true, enabled = true))
    }

    @Test
    fun `shared camera needs the setting turned on`() {
        assertFalse(SharedCameraHost.wanted(dualLensDepth = false, safeMode = false, failedBefore = false, enabled = false))
    }

    @Test
    fun `exposure is settled only in a final metering state`() {
        assertTrue(SharedCameraHost.isExposureSettled(CameraMetadata.CONTROL_AE_STATE_CONVERGED))
        assertTrue(SharedCameraHost.isExposureSettled(CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED))
        assertFalse(SharedCameraHost.isExposureSettled(CameraMetadata.CONTROL_AE_STATE_SEARCHING))
        assertFalse(SharedCameraHost.isExposureSettled(null))
    }
}
