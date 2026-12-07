package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.sphereslam.math.RigidMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** The projection is checked by round-trip through [WallMeasure]'s independent unprojection. */
class OutlineProjectionTest {
    private val proj: FloatArray = run {
        val f = (1.0 / kotlin.math.tan(Math.toRadians(30.0))).toFloat()
        val aspect = 0.5f; val n = 0.1f; val fa = 100f
        floatArrayOf(
            f / aspect, 0f, 0f, 0f,
            0f, f, 0f, 0f,
            0f, 0f, (fa + n) / (n - fa), -1f,
            0f, 0f, 2f * fa * n / (n - fa), 0f,
        )
    }

    private fun yawThenTranslate(deg: Float, x: Float, y: Float, z: Float): FloatArray {
        val r = Math.toRadians(deg.toDouble()); val c = cos(r).toFloat(); val s = sin(r).toFloat()
        return floatArrayOf(c, 0f, -s, 0f, 0f, 1f, 0f, 0f, s, 0f, c, 0f, x, y, z, 1f)
    }

    @Test
    fun `projected corners unproject back to the same wall-local corners`() {
        val wall = yawThenTranslate(30f, 0.3f, -0.1f, -3.5f)
        val view = RigidMath.rigidInverse(yawThenTranslate(-8f, 0.2f, 0.1f, 0.4f))
        val pts = floatArrayOf(-0.5f, 0.3f, 0.6f, 0.25f, 0.55f, -0.35f, -0.45f, -0.3f)
        val screen = OutlineProjection.toScreen(pts, wall, view, proj)
        for (i in 0 until 4) {
            val ray = WallMeasure.screenRay(screen[2 * i], screen[2 * i + 1], view, proj)!!
            val back = WallMeasure.intersectWallLocal(ray, wall)!!
            assertEquals(pts[2 * i], back[0], 2e-3f)
            assertEquals(pts[2 * i + 1], back[1], 2e-3f)
        }
    }

    @Test
    fun `a corner behind the camera is NaN, the others survive`() {
        val wall = yawThenTranslate(0f, 0f, 0f, -3f)
        val view = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        // Wall frame placed 3 m ahead; a second frame 3 m BEHIND is simulated by moving the frame.
        val ahead = OutlineProjection.toScreen(floatArrayOf(0f, 0f), wall, view, proj)
        assertEquals(0.5f, ahead[0], 1e-4f); assertEquals(0.5f, ahead[1], 1e-4f)
        val behind = OutlineProjection.toScreen(floatArrayOf(0f, 0f), yawThenTranslate(0f, 0f, 0f, 3f), view, proj)
        assertTrue(behind[0].isNaN() && behind[1].isNaN())
    }

    @Test
    fun `non-finite input and bad matrices give NaN, not a crash`() {
        val id = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        val out = OutlineProjection.toScreen(floatArrayOf(Float.NaN, 0f, 1f, 1f), id, id, proj)
        assertTrue(out[0].isNaN())
        assertEquals(2, OutlineProjection.toScreen(floatArrayOf(1f, 1f), FloatArray(3), id, proj).size)
    }

    @Test
    fun `corners re-expressed in another frame match a hand-built translation and yaw`() {
        val anchor = yawThenTranslate(0f, 1f, 0f, -2f)
        val frame = yawThenTranslate(90f, 1.5f, 0.2f, -2f)          // overlay base, yawed a quarter turn
        val xyz = OutlineProjection.toFrameXyz(floatArrayOf(1f, 0f, 0f, 1f), frame, anchor)!!
        // yaw 90 about Y maps local +x to world -z, local +y to +y; then subtract the anchor.
        assertEquals(0.5f, xyz[0], 1e-5f); assertEquals(0.2f, xyz[1], 1e-5f); assertEquals(-1f, xyz[2], 1e-5f)
        assertEquals(0.5f, xyz[3], 1e-5f); assertEquals(1.2f, xyz[4], 1e-5f); assertEquals(0f, xyz[5], 1e-5f)
    }

    @Test
    fun `toFrameXyz refuses malformed input`() {
        val id = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
        org.junit.Assert.assertNull(OutlineProjection.toFrameXyz(floatArrayOf(1f), id, id))
        org.junit.Assert.assertNull(OutlineProjection.toFrameXyz(floatArrayOf(1f, 1f), FloatArray(3), id))
    }
}
