package com.hereliesaz.graffitixr.feature.ar.anticipation

import com.hereliesaz.sphereslam.camera.CameraIntrinsics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineViewWindowTest {

    private val camera = CameraIntrinsics(500f, 500f, 320f, 240f, 640, 480)

    /** Twenty views, ten standing 1 m off the wall and ten 8 m off it. */
    private val views = (0 until 20).associate { "v$it" to if (it < 10) 1.0 else 8.0 }

    @Test
    fun `keeps the views near the camera's stand-off`() {
        assertEquals((10 until 20).map { "v$it" }.toSet(), OutlineViewWindow.outside(views, 1.2))
    }

    @Test
    fun `a camera farther than every view keeps the farthest`() {
        assertEquals((0 until 10).map { "v$it" }.toSet(), OutlineViewWindow.outside(views, 100.0))
    }

    @Test
    fun `never narrows to fewer than the minimum, and ignores a bad stand-off`() {
        val few = (0 until 10).associate { "v$it" to if (it < 3) 1.0 else 8.0 }
        assertTrue(OutlineViewWindow.outside(few, 1.0).isEmpty())
        assertTrue(OutlineViewWindow.outside(views, Double.NaN).isEmpty())
        assertTrue(OutlineViewWindow.outside(views, -1.0).isEmpty())
        assertTrue(OutlineViewWindow.outside(emptyMap<String, Double>(), 1.0).isEmpty())
    }

    @Test
    fun `stand-off of a square-on view is its distance in metres`() {
        val plan = HalfSphere.view(640, 480, camera, 2.0, 0.0, 0.0, 0.0, HalfSphere.Kind.POLE, HalfSphere.Site(0, 0, 0))
        assertNotNull(plan)
        assertEquals(1.0, OutlineViewWindow.standoffMeters(plan!!, camera, 0.5), 1e-6)
    }

    @Test
    fun `the window lifts after a while and returns after a rest`() {
        val gate = OutlineWindowGate()
        assertEquals(2.0, gate.effective(2.0, 0L)!!, 1e-9)
        assertNotNull(gate.effective(2.0, OutlineWindowGate.MAX_NARROWED_MS - 1))
        assertNull(gate.effective(2.0, OutlineWindowGate.MAX_NARROWED_MS))
        assertNull(gate.effective(2.0, OutlineWindowGate.MAX_NARROWED_MS + OutlineWindowGate.REST_MS - 1))
        assertNotNull(gate.effective(2.0, OutlineWindowGate.MAX_NARROWED_MS + OutlineWindowGate.REST_MS))
        assertNull(gate.effective(null, 100_000L))
    }
}
