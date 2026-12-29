package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.FusionState
import com.hereliesaz.sphereslam.math.RigidMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** ARCore's image pose as PoseFusion's second source. */
class ImageTargetFusionTest {
    private fun pose(yaw: Float, x: Float, y: Float, z: Float) = floatArrayOf(
        cos(yaw), 0f, -sin(yaw), 0f,
        0f, 1f, 0f, 0f,
        sin(yaw), 0f, cos(yaw), 0f,
        x, y, z, 1f,
    )

    private val identity = pose(0f, 0f, 0f, 0f)
    private val step = PoseFusion.IMAGE_FIX_INTERVAL_NS

    @Test
    fun `an image pose of an undrifted wall gives the same anchor as a PnP fix of it`() {
        val view = pose(0.3f, 0.2f, -0.1f, -1.4f)
        val camFromFp = pose(-0.15f, 0.05f, 0.02f, 0.1f)
        val captureAnchorCam = pose(0.4f, -0.2f, 0.1f, 1.3f)
        val fpFromImage = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 1f, 0f, 0f, 0.1f, 0.2f, 1.2f, 1f)
        // world <- Doodle = inverse(view) · (CV->GL) · camFromFp
        val worldFromFp = RigidMath.multiply(RigidMath.rigidInverse(view), RigidMath.glViewToCv(camFromFp))
        val worldFromImage = RigidMath.multiply(worldFromFp, fpFromImage)

        assertArrayEquals(
            PoseFusion.composeCorrected(view, camFromFp, captureAnchorCam),
            ImageTargetPose.correctedAnchor(worldFromImage, fpFromImage, captureAnchorCam),
            1e-5f,
        )
    }

    @Test
    fun `an agreeing fix eases in, and fixes are spaced`() {
        val fusion = PoseFusion()
        val fix = pose(0f, 0.1f, 0f, 0f)
        val first = fusion.currentAnchorFromImage(identity, fix, step, 0f)
        assertEquals(0.1f * PoseFusion.BASE_ALPHA, first[12], 1e-6f)
        // The next render frame is too soon to count as another observation.
        assertEquals(first[12], fusion.currentAnchorFromImage(identity, fix, step + 16_000_000L, 0f)[12], 0f)
        assertTrue(fusion.currentAnchorFromImage(identity, fix, 2 * step, 0f)[12] > first[12])
    }

    @Test
    fun `a diverged fix needs agreement before it moves the overlay`() {
        val fusion = PoseFusion()
        val far = pose(0f, 1f, 0f, 0f)
        assertEquals(0f, fusion.currentAnchorFromImage(identity, far, step, 0f)[12], 0f)
        assertEquals(0f, fusion.currentAnchorFromImage(identity, far, 2 * step, 0f)[12], 0f)
        assertEquals(FusionState.RELOCK_REFUSED, fusion.diagnostics().state)
        assertEquals(1f, fusion.currentAnchorFromImage(identity, far, 3 * step, 0f)[12], 1e-5f)
        assertEquals(FusionState.COLD_SNAP, fusion.diagnostics().state)
    }

    @Test
    fun `a reloc result published while the image drives is not applied afterwards`() {
        val fusion = PoseFusion()
        fusion.currentAnchorFromImage(identity, identity, step, consumedRelocSeq = 5f)
        val reloc = FloatArray(19).also { identity.copyInto(it); it[12] = 2f; it[16] = 40f; it[17] = 40f; it[18] = 5f }
        assertEquals(0f, fusion.currentAnchor(identity, identity, reloc, identity, 0f)[12], 0f)
    }

    @Test
    fun `a standing database is rebuilt no oftener than the interval`() {
        assertTrue(ImageTargetFeeder.rebuildDue(hasCurrent = false, sinceLastBuildMs = 0))
        assertFalse(ImageTargetFeeder.rebuildDue(hasCurrent = true, sinceLastBuildMs = ImageTargetFeeder.POLL_MS))
        assertTrue(
            ImageTargetFeeder.rebuildDue(hasCurrent = true, sinceLastBuildMs = ImageTargetFeeder.MIN_REBUILD_INTERVAL_MS),
        )
    }

    @Test
    fun `a rejected picture never replaces a standing database`() {
        assertTrue(ImageTargetFeeder.keepStanding(true, originalRejected = true, latestRejected = false))
        assertTrue(ImageTargetFeeder.keepStanding(true, originalRejected = false, latestRejected = true))
        assertFalse(ImageTargetFeeder.keepStanding(true, originalRejected = false, latestRejected = false))
        assertFalse(ImageTargetFeeder.keepStanding(false, originalRejected = true, latestRejected = false))
    }
}
