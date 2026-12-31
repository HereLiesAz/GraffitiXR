package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.RelocReject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Da3PriorTest {

    private val intrinsics = floatArrayOf(100f, 100f, 50f, 50f)
    // Sixteen wall points 2 m ahead, and where the photo shows them.
    private val points = FloatArray(48) { i -> when (i % 3) { 0 -> (i / 3 % 4) * 0.2f - 0.3f; 1 -> (i / 3 / 4) * 0.2f - 0.3f; else -> 2f } }
    private val keypoints = FloatArray(32) { i -> 50f + 100f * points[3 * (i / 2) + i % 2] / 2f }

    // DA3 sees the wall 1 unit away, so a unit is 2 m; the second view is 0.1 units to the side.
    private val pair = Da3Pair(
        100, 100, 1f, FloatArray(20_000) { 1f },
        floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 0.1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f),
    )

    @Test
    fun `the movement is scaled by the doodle's own points`() {
        val prior = Da3Prior.camFromDoodle(pair, keypoints, points, intrinsics)
        assertNotNull(prior)
        assertEquals(1f, prior!![0], 1e-6f)
        assertEquals(0.2f, prior[12], 1e-5f)
        assertEquals(0f, prior[14], 1e-5f)
    }

    @Test
    fun `points that are not in the photo's camera give no prior`() {
        val elsewhere = FloatArray(32) { keypoints[it] + 40f }
        assertNull(Da3Prior.camFromDoodle(pair, elsewhere, points, intrinsics))
    }

    @Test
    fun `it waits for steady failure and then cools down`() {
        val schedule = Da3Schedule()
        assertFalse(schedule.due(0, true, RelocReject.FEW_MATCHES))
        assertTrue(schedule.due(Da3Schedule.PATIENCE_MS, true, RelocReject.PNP_FAILED))
        assertFalse(schedule.due(Da3Schedule.PATIENCE_MS + 100, true, RelocReject.FEW_MATCHES))
        assertFalse(schedule.due(100_000, true, RelocReject.OK))
        assertFalse(schedule.due(100_100, true, RelocReject.FEW_MATCHES))
    }
}
