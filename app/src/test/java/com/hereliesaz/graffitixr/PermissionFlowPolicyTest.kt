package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionFlowPolicyTest {

    @Test
    fun `a fresh install is asked everything, camera first`() {
        assertEquals(
            listOf(PermissionStep.CAMERA, PermissionStep.LOCATION, PermissionStep.GOOGLE),
            PermissionFlowPolicy.pending(cameraGranted = false, locationGranted = false, googleUnasked = true),
        )
    }

    @Test
    fun `what is already answered is not asked`() {
        assertEquals(
            listOf(PermissionStep.LOCATION),
            PermissionFlowPolicy.pending(cameraGranted = true, locationGranted = false, googleUnasked = false),
        )
    }
}
