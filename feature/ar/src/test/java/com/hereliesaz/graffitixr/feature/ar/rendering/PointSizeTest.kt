package com.hereliesaz.graffitixr.feature.ar.rendering

import org.junit.Assert.assertTrue
import org.junit.Test

class PointSizeTest {
    @Test
    fun `point cloud points stay small`() {
        assertTrue(PointCloudRenderer.POINT_SIZE_PX <= 4f)
        assertTrue(ArDebugRenderer.POINT_SIZE_PX <= 4f)
    }
}
