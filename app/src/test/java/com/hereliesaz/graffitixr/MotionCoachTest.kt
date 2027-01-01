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
    fun `turning goes all the way round and up and down, camera outward`() {
        val poses = (0..96).map { phonePose(CoachMotion.TURN, it / 96f) }
        for (p in poses) {
            val yaw = Math.toRadians(p.yaw.toDouble())
            val pitch = Math.toRadians(p.pitch.toDouble())
            assertEquals(TURN_RADIUS * (kotlin.math.cos(pitch) * kotlin.math.sin(yaw)).toFloat(), p.x, 0.01f)
            assertEquals(-TURN_RADIUS * kotlin.math.sin(pitch).toFloat(), p.y, 0.01f)
            assertEquals(TURN_RADIUS * (kotlin.math.cos(pitch) * kotlin.math.cos(yaw)).toFloat(), p.z, 0.01f)
        }
        assertEquals(360f, poses.last().yaw - poses.first().yaw, 0.01f)
        assertTrue(poses.any { it.pitch > 30f } && poses.any { it.pitch < -30f })
        assertEquals(poses.first().y, poses.last().y, 0.01f)
    }

    @Test
    fun `closer means towards the wall, and rising keeps the camera on the spot`() {
        assertTrue(phonePose(CoachMotion.CLOSER, 0.7f).z > phonePose(CoachMotion.CLOSER, 0f).z)
        // Lower than the spot, it tips back further to stay on it.
        assertTrue(phonePose(CoachMotion.RISE, 0.75f).pitch > phonePose(CoachMotion.RISE, 0.25f).pitch)
    }

    @Test
    fun `one lens sways first, two do not`() {
        fun at(mono: Boolean, splats: Int) =
            coachMotion(false, true, true, false, false, ScanPhase.WALL, splats, mono = mono)
        assertEquals(CoachMotion.SWAY, at(true, 100))
        assertEquals(CoachMotion.BUILD, at(true, SWAY_UNTIL))
        assertEquals(CoachMotion.BUILD, at(false, 100))
    }

    @Test
    fun `the top leads the sway and the arm moves it sideways, toward and away`() {
        val right = phonePose(CoachMotion.SWAY, 0.25f)
        assertEquals(SWAY_LEAN, right.roll, 0.01f)
        // Further over than the wrist alone would take it.
        assertTrue(right.x > SWAY_ARM)
        assertTrue(phonePose(CoachMotion.SWAY, 0.75f).x < -SWAY_ARM)
        assertTrue(phonePose(CoachMotion.SWAY, 0.125f).z > 0f && phonePose(CoachMotion.SWAY, 0.375f).z < 0f)
    }

    @Test
    fun `the phone stays inside the drawing and the loops do not jump`() {
        for (m in CoachMotion.entries) {
            for (i in 0..100) {
                val p = phonePose(m, i / 100f)
                assertTrue("$m at $i", abs(p.x) <= 1.5f && abs(p.y) <= 1f && p.z > -3f)
            }
        }
        for (m in listOf(CoachMotion.BUILD, CoachMotion.RISE, CoachMotion.SWAY)) {
            assertTrue(abs(phonePose(m, 0f).x - phonePose(m, 1f).x) < 0.01f)
        }
    }
}
