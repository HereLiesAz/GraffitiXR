package com.hereliesaz.graffitixr.feature.ar.eval

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkTruthPoseTest {
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    @Test fun `no capture pose means no truth`() {
        assertNull(markTruthPose(FloatArray(36), null, identity))
    }

    @Test fun `truth follows the reloc result, not a stored anchor`() {
        // camera_from_doodle 0.5 m along x, solved from an identity view.
        val reloc = FloatArray(36)
        identity.copyInto(reloc)
        reloc[12] = 0.5f
        identity.copyInto(reloc, 19)
        // Doodle.captureAnchorCam is V_cv(capture) * anchorModel: for an identity view and an anchor
        // at the origin, that is the GL->CV axis flip.
        val captureAnchorCam = identity.copyOf().also { it[5] = -1f; it[10] = -1f }
        val truth = markTruthPose(reloc, captureAnchorCam, identity)!!
        val expected = identity.copyOf().also { it[12] = 0.5f }
        assertArrayEquals(expected, truth, 1e-5f)
    }
}
