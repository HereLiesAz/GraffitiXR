package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.sphereslam.math.RigidMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * The surface edges as a tracking target: the frame maths that lets a project with saved edges and no
 * Doodle relocate and build paint progress the way a Doodle does. Pure; no device.
 */
class EdgeFrameTest {
    private val square = listOf(0f, 0f, 2f, 0f, 2f, 1f, 0f, 1f)
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    private val identity3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    /** Rotation about world Y by [deg], then translation, column-major. */
    private fun yawPose(deg: Float, tx: Float, ty: Float, tz: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble())
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        return floatArrayOf(c, 0f, -s, 0f, 0f, 1f, 0f, 0f, s, 0f, c, 0f, tx, ty, tz, 1f)
    }

    private fun assertClose(expected: FloatArray, actual: FloatArray, eps: Float = 1e-5f) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) {
            assertEquals("element $i: expected ${expected.toList()} actual ${actual.toList()}", expected[i], actual[i], eps)
        }
    }

    // ── gate ──────────────────────────────────────────────────────────────────────────────────

    @Test fun `edges alone are an edges-only target`() = assertTrue(EdgeFrame.isEdgesOnly(false, square))

    @Test fun `a Doodle keeps the Doodle path even with edges`() = assertFalse(EdgeFrame.isEdgesOnly(true, square))

    @Test fun `no edges, two corners, an odd list or a NaN is not a target`() {
        assertFalse(EdgeFrame.isEdgesOnly(false, emptyList()))
        assertFalse(EdgeFrame.isEdgesOnly(false, listOf(0f, 0f, 1f, 1f)))
        assertFalse(EdgeFrame.isEdgesOnly(false, square + 1f))
        assertFalse(EdgeFrame.isEdgesOnly(false, listOf(0f, 0f, 1f, 0f, Float.NaN, 1f)))
    }

    @Test fun `three corners are enough, like hasTrackingTarget`() =
        assertTrue(EdgeFrame.isEdgesOnly(false, listOf(0f, 0f, 1f, 0f, 0f, 1f)))

    // ── corners in E ──────────────────────────────────────────────────────────────────────────

    @Test fun `corners are handed to native as x y 0 in E`() {
        val xyz = EdgeFrame.cornersXyz(square.toFloatArray())
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 2f, 0f, 0f, 2f, 1f, 0f, 0f, 1f, 0f), xyz, 0f)
    }

    // ── the anchor <-> E convention ───────────────────────────────────────────────────────────

    @Test fun `anchorCam is a proper rotation that sends the anchor's +Y to the wall normal`() {
        val q = EdgeFrame.anchorCam()
        // Columns are images of the anchor axes: x -> x, y -> E.z (the normal), z -> -E.y.
        assertArrayEquals(floatArrayOf(1f, 0f, 0f), floatArrayOf(q[0], q[1], q[2]), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f), floatArrayOf(q[4], q[5], q[6]), 0f)
        assertArrayEquals(floatArrayOf(0f, -1f, 0f), floatArrayOf(q[8], q[9], q[10]), 0f)
        val det = q[0] * (q[5] * q[10] - q[6] * q[9]) - q[4] * (q[1] * q[10] - q[2] * q[9]) + q[8] * (q[1] * q[6] - q[2] * q[5])
        assertEquals(1f, det, 1e-6f)
    }

    @Test fun `a live anchor built from E as A = E times Q recovers Q`() {
        val e = yawPose(30f, 1f, 0.5f, -2f)
        val a = RigidMath.multiply(e, EdgeFrame.anchorCam())
        val q = EdgeFrame.liveAnchorCam(e, a)
        assertNotNull(q)
        assertClose(EdgeFrame.anchorCam(), q!!)
    }

    @Test fun `a hit-test anchor whose axes differ from E gets its own Q`() {
        val e = yawPose(10f, 0f, 0f, -1f)
        val a = RigidMath.multiply(yawPose(-50f, 0f, 0f, -1f), identity)   // some other rotation, same origin
        val q = EdgeFrame.liveAnchorCam(e, a)!!
        // E * Q must give back A's rotation: that is what fusion composes with.
        val back = RigidMath.multiply(e, q)
        assertClose(a, back)
    }

    @Test fun `liveAnchorCam refuses the wrong size and a non-rotation`() {
        assertNull(EdgeFrame.liveAnchorCam(FloatArray(9), identity))
        val scaled = identity.copyOf().also { it[0] = 3f }
        assertNull(EdgeFrame.liveAnchorCam(scaled, identity))
    }

    @Test fun `relock fix composed with Q is the return-visit anchor A = E times Q`() {
        // The whole relocation contract in one place: native reports camFromE (OpenCV camera); the renderer
        // composes it the way it does for a Doodle (PoseFusion.composeCorrected) with captureAnchorCam = Q;
        // the anchor that comes out must be E's world pose times Q, i.e. the anchor whose +Y is the wall normal.
        val e = yawPose(25f, 0.3f, 1.1f, -2.5f)
        val view = RigidMath.rigidInverse(yawPose(-12f, 0.1f, 1.4f, 0.2f))   // GL world -> camera
        val camFromE = EdgeFrame.camFromFrameCv(view, e)
        val anchor = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.composeCorrected(view, camFromE, EdgeFrame.anchorCam())
        assertClose(RigidMath.multiply(e, EdgeFrame.anchorCam()), anchor, 1e-4f)
    }

    // ── the earth-frame record ────────────────────────────────────────────────────────────────

    @Test fun `identity everything gives the flip of the GL to OpenCV camera`() {
        val rec = EdgeFrame.earthFrameRecord(identity, identity, identity3)!!
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f), rec, 1e-6f)
    }

    @Test fun `the camera centre is where the camera stands in E`() {
        // E is 2 m straight ahead of an identity camera (GL looks down -z): the camera is +2 on E's z.
        val e = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -2f, 1f)
        val rec = EdgeFrame.earthFrameRecord(e, identity, identity3)!!
        assertArrayEquals(floatArrayOf(0f, 0f, 2f), floatArrayOf(rec[9], rec[10], rec[11]), 1e-6f)
    }

    @Test fun `the record is reproduced from itself, so a reopen's sensor guess is the capture pose`() {
        // Capture: E at some pose, camera at some other, a compass attitude. Reopen: native builds
        // camFromE = (earthFromCam_now)^T * (earth <- E) with centre from the record. When the phone is held
        // as it was, that is exactly the capture camFromE.
        val e = yawPose(40f, 1f, 0.2f, -3f)
        val view = RigidMath.rigidInverse(yawPose(15f, 0.4f, 1.3f, 0.5f))
        val att = floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)   // a yaw of the phone against north
        val rec = EdgeFrame.earthFrameRecord(e, view, att)!!
        val camFromE = EdgeFrame.camFromFrameCv(view, e)
        // Rg = att^T * eD (row-major), tg = -(Rg * centre)
        val eD = rec.copyOfRange(0, 9)
        val rg = FloatArray(9) { i ->
            val r = i / 3; val c = i % 3
            var s = 0f
            for (k in 0 until 3) s += att[k * 3 + r] * eD[k * 3 + c]
            s
        }
        for (r in 0 until 3) for (c in 0 until 3) {
            assertEquals("R[$r][$c]", camFromE[c * 4 + r], rg[r * 3 + c], 1e-5f)
        }
        for (r in 0 until 3) {
            var t = 0f
            for (k in 0 until 3) t -= rg[r * 3 + k] * rec[9 + k]
            assertEquals("t[$r]", camFromE[12 + r], t, 1e-5f)
        }
    }

    @Test fun `a record is refused without a usable attitude or a pose`() {
        assertNull(EdgeFrame.earthFrameRecord(identity, identity, FloatArray(4)))
        assertNull(EdgeFrame.earthFrameRecord(FloatArray(3), identity, identity3))
        assertNull(EdgeFrame.earthFrameRecord(identity, identity, FloatArray(9) { Float.NaN }))
        // An attitude that is not a rotation would write a record native then drops.
        assertNull(EdgeFrame.earthFrameRecord(identity, identity, floatArrayOf(2f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)))
    }

    @Test fun `usable record means twelve floats with a rotation`() {
        assertTrue(EdgeFrame.isUsableRecord(listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 5f, 5f, 5f)))
        assertFalse(EdgeFrame.isUsableRecord(emptyList()))
        assertFalse(EdgeFrame.isUsableRecord(listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)))
        assertFalse(EdgeFrame.isUsableRecord(listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f)))   // a mirror
        assertFalse(EdgeFrame.isUsableRecord(listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, Float.NaN, 0f)))
    }

    @Test fun `the wall normal is E's z axis in the earth frame`() {
        // earth <- E with E.z along earth +Y: third column is (0,1,0).
        val rec = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f)
        // columns of the row-major matrix: col 2 = (rec[2], rec[5], rec[8]) = (0, 1, 0)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f), EdgeFrame.normalEnu(rec)!!, 1e-6f)
        assertNull(EdgeFrame.normalEnu(null))
        assertNull(EdgeFrame.normalEnu(FloatArray(5)))
    }
}
