package com.hereliesaz.graffitixr.feature.ar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LostTrackingDeadReckoningTest {
    private val identity3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val identity4 = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    /** Row-major rotation of the camera about its own down (OpenCV +Y) axis by [deg]: a pan. */
    private fun yaw(deg: Double): FloatArray {
        val a = Math.toRadians(deg); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
        return floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c)
    }

    @Test
    fun noTurnLeavesTheViewAlone() {
        val view = FloatArray(16) { it * 0.1f + 1f }
        val out = FloatArray(16)
        LostTrackingDeadReckoning.apply(view, identity3, identity3, out)
        assertArrayEquals(view, out, 1e-6f)
    }

    @Test
    fun theDeltaIsARotationWithNoTranslation() {
        val d = LostTrackingDeadReckoning.rotationDeltaGl(identity3, yaw(30.0))
        assertEquals(0f, d[12], 0f); assertEquals(0f, d[13], 0f); assertEquals(0f, d[14], 0f)
        assertEquals(1f, d[15], 0f)
        // Orthonormal columns.
        for (c in 0..2) {
            val n = d[c * 4] * d[c * 4] + d[c * 4 + 1] * d[c * 4 + 1] + d[c * 4 + 2] * d[c * 4 + 2]
            assertEquals(1f, n, 1e-5f)
        }
    }

    @Test
    fun turningTheCameraThenTurningBackIsTheIdentity() {
        val there = LostTrackingDeadReckoning.rotationDeltaGl(identity3, yaw(40.0))
        val back = LostTrackingDeadReckoning.rotationDeltaGl(yaw(40.0), identity3)
        val prod = FloatArray(16)
        for (c in 0..3) for (r in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += back[k * 4 + r] * there[c * 4 + k]
            prod[c * 4 + r] = sum
        }
        assertArrayEquals(identity4, prod, 1e-5f)
    }

    @Test
    fun aPointStraightAheadMovesTheWayTheCameraTurnedAway() {
        // The camera looks down -Z in GL. A wall point 2 m ahead sits at (0, 0, -2). Turning the phone
        // about its own vertical axis moves that point sideways in the camera frame, by about 2·sin(angle).
        val out = FloatArray(16)
        LostTrackingDeadReckoning.apply(identity4, identity3, yaw(10.0), out)
        val x = out[0] * 0f + out[4] * 0f + out[8] * -2f + out[12]
        assertEquals(2.0 * Math.sin(Math.toRadians(10.0)), Math.abs(x).toDouble(), 0.05)
    }
}
