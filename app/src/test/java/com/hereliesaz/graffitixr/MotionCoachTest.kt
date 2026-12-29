package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.ScanPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MotionCoachTest {
    private fun motion(
        busy: Boolean = false,
        tracking: Boolean = true,
        searching: Boolean = false,
        anchored: Boolean = false,
        phase: ScanPhase = ScanPhase.WALL,
        splats: Int = 0,
    ) = coachMotion(busy, true, tracking, searching, anchored, phase, splats)

    @Test
    fun `each need has its motion`() {
        assertEquals(CoachMotion.TURN, motion(phase = ScanPhase.AMBIENT))
        assertEquals(CoachMotion.BUILD, motion(splats = 100))
        assertEquals(CoachMotion.CLOSER, motion(splats = 10_000))
        assertEquals(CoachMotion.RISE, motion(splats = 30_000))
        assertEquals(CoachMotion.AIM, motion(searching = true, anchored = true))
        assertEquals(CoachMotion.AIM, motion(tracking = false))
    }

    @Test
    fun `co-op guests look for the host's marks, and a dropped link calls them back`() {
        fun guest(anchored: Boolean, reconnecting: Boolean = false) = coachMotion(
            false, true, true, false, anchored, ScanPhase.WALL, 0, guest = true, reconnecting = reconnecting,
        )
        assertEquals(CoachMotion.MATCH, guest(anchored = false))
        assertNull(guest(anchored = true))
        assertEquals(CoachMotion.APPROACH, guest(anchored = true, reconnecting = true))
    }

    @Test
    fun `nothing moves when busy, locked or mapped`() {
        assertNull(motion(busy = true, searching = true))
        assertNull(motion(anchored = true))
        assertNull(motion(splats = 50_000))
        assertNull(coachMotion(false, false, false, true, false, ScanPhase.WALL, 0))
    }

    @Test
    fun `the phone stays inside the drawing and the loops do not jump`() {
        for (m in CoachMotion.entries) {
            for (i in 0..100) {
                val p = phonePose(m, i / 100f)
                assertTrue("$m at $i", abs(p.x) <= 1.5f && abs(p.y) <= 1f && p.z > -3f)
            }
        }
        for (m in listOf(CoachMotion.BUILD, CoachMotion.RISE)) {
            assertTrue(abs(phonePose(m, 0f).x - phonePose(m, 1f).x) < 0.01f)
        }
    }
}
