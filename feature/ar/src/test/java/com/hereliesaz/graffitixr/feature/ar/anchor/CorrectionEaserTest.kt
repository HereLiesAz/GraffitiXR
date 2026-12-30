package com.hereliesaz.graffitixr.feature.ar.anchor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class CorrectionEaserTest {

    private val frameNs = 16_000_000L

    private fun pose(x: Float = 0f, yawDeg: Float = 0f): FloatArray {
        val r = Math.toRadians(yawDeg.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(c,0f,-s,0f, 0f,1f,0f,0f, s,0f,c,0f, x,0f,0f,1f)
    }

    private fun CorrectionEaser.at(
        target: FloatArray,
        ns: Long,
        key: Any = 1,
        lost: Boolean = false,
        step: FloatArray? = null,
    ) = update(target, ns, key, lost, step)

    private fun easerAtRest() = CorrectionEaser().apply { at(pose(), 0L) }

    @Test fun `the first pose is drawn at once`() {
        assertEquals(0.1f, CorrectionEaser().at(pose(x = 0.1f), 0L)[12], 1e-6f)
    }

    @Test fun `a correction is eased in and lands on the target`() {
        val easer = easerAtRest()
        val first = easer.at(pose(x = 0.1f), frameNs)[12]
        assertTrue(first > 0f && first < 0.05f)
        var drawn = first
        for (i in 2..16) drawn = easer.at(pose(x = 0.1f), i * frameNs)[12]
        assertTrue(drawn > 0.09f) // about 250 ms in
        for (i in 17..60) drawn = easer.at(pose(x = 0.1f), i * frameNs)[12]
        assertEquals(0.1f, drawn, 1e-6f)
    }

    @Test fun `the ease does not depend on the frame rate`() {
        val fast = easerAtRest()
        val slow = easerAtRest()
        var a = 0f
        var b = 0f
        for (i in 1..12) a = fast.at(pose(x = 0.1f), i * 8_000_000L)[12]
        for (i in 1..3) b = slow.at(pose(x = 0.1f), i * 32_000_000L)[12]
        assertEquals(a, b, 1e-4f)
    }

    @Test fun `a target inside the deadband does not move the drawing`() {
        val easer = easerAtRest()
        val drawn = easer.at(pose(x = 0.002f, yawDeg = 0.15f), frameNs)
        assertArrayEquals(pose(), drawn, 1e-6f)
    }

    @Test fun `what remains after any correction is within the deadband`() {
        val easer = easerAtRest()
        val target = pose(x = 0.004f, yawDeg = 1f)
        var drawn = pose()
        for (i in 1..60) drawn = easer.at(target, i * frameNs)
        assertTrue(
            CorrectionEaser.within(drawn, target, CorrectionEaser.DEADBAND_M, CorrectionEaser.DEADBAND_DEG),
        )
    }

    @Test fun `a changed snap key is drawn at once`() {
        val easer = easerAtRest()
        assertEquals(0.1f, easer.at(pose(x = 0.1f), frameNs, key = 2)[12], 1e-6f)
    }

    @Test fun `lost tracking and the frame after it are drawn at once`() {
        val easer = easerAtRest()
        assertEquals(0.05f, easer.at(pose(x = 0.05f), frameNs, lost = true)[12], 1e-6f)
        assertEquals(0.1f, easer.at(pose(x = 0.1f), 2 * frameNs)[12], 1e-6f)
    }

    @Test fun `a relock sized jump is drawn at once`() {
        val easer = easerAtRest()
        assertEquals(0.5f, easer.at(pose(x = 0.5f), frameNs)[12], 1e-6f)
    }

    @Test fun `a backbone step is eased from where the drawing was`() {
        val easer = easerAtRest()
        // The backbone moved +10 cm, so the old place is -10 cm from it.
        val drawn = easer.at(pose(), frameNs, step = pose(x = -0.1f))[12]
        assertTrue(drawn < -0.05f && drawn > -0.1f)
    }
}
