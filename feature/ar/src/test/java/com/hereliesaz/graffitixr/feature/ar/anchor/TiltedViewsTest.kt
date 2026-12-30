package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.Doodle
import com.hereliesaz.graffitixr.feature.ar.anchor.StandaloneFingerprintBuilder.DetectedFeatures
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.opencv.core.KeyPoint

/** The views from the sides and above and below, and how their features join the Doodle. */
class TiltedViewsTest {
    @get:Rule val folder = TemporaryFolder()

    // Camera at the origin looking down +z (CV), wall at z = 2; fx = fy = 500, centre (320, 320).
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    private val intr = floatArrayOf(500f, 500f, 320f, 320f)
    private val point = floatArrayOf(0f, 0f, 2f)
    private val square = floatArrayOf(200f, 200f, 440f, 440f)

    private fun plan(normal: FloatArray = floatArrayOf(0f, 0f, -1f)) =
        TiltedViews.plan(640, 640, square, identity, intr, point, normal, 640)

    private fun apply(h: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val w = h[6] * u + h[7] * v + h[8]
        return (h[0] * u + h[1] * v + h[2]) / w to (h[3] * u + h[4] * v + h[5]) / w
    }

    @Test
    fun `a wall faced squarely gives every view, foreshortened the way it was turned`() {
        val tilts = plan()
        assertEquals(TiltedViews.ANGLES.size, tilts.size)
        tilts.zip(TiltedViews.ANGLES).forEach { (tilt, angle) ->
            if (angle.first != 0f) assertTrue(tilt.width < tilt.height) else assertTrue(tilt.height < tilt.width)
        }
    }

    @Test
    fun `a view's feature goes back to the photo pixel it came from`() {
        for (tilt in plan()) {
            val (x, y) = apply(tilt.toView, 250f, 390f)
            val back = TiltedViews.mapBack(
                DetectedFeatures(floatArrayOf(x, y), byteArrayOf(7), 1, 1, 0), tilt, 640, 640, 10,
            )!!
            assertArrayEquals(floatArrayOf(250f, 390f), back.positions, 0.05f)
        }
    }

    @Test
    fun `what lies outside the photo is dropped and the count is bounded`() {
        val tilt = plan().first()
        val inside = apply(tilt.toView, 300f, 300f)
        val edge = apply(tilt.toView, 2f, 300f)
        val found = DetectedFeatures(
            floatArrayOf(edge.first, edge.second, inside.first, inside.second, inside.first, inside.second),
            byteArrayOf(1, 2, 3), 3, 1, 0,
        )
        val back = TiltedViews.mapBack(found, tilt, 640, 640, 1)!!
        assertEquals(1, back.rows)
        assertArrayEquals(byteArrayOf(2), back.descriptorsData)
    }

    @Test
    fun `a view that would see an already slanted wall edge on is not made`() {
        // The wall turned 50 degrees: swinging 30 or 45 the wrong way would pass 70.
        val s = kotlin.math.sin(Math.toRadians(50.0)).toFloat()
        val c = kotlin.math.cos(Math.toRadians(50.0)).toFloat()
        assertEquals(4, plan(floatArrayOf(s, 0f, -c)).size)
    }

    private val work = DeferredCloseUps(
        views = emptyList(), perView = 30, superPoint = false, viewSide = 960,
        cvView = identity, intr = intr, planePoint = point, planeNormal = floatArrayOf(0f, 0f, -1f),
    )

    private fun row(fill: Int) = ByteArray(32) { fill.toByte() }

    private val base = Doodle(
        keypoints = listOf(KeyPoint(320f, 320f, 7f)),
        points3d = listOf(0f, 0f, 2f),
        descriptorsData = row(0),
        descriptorsRows = 1, descriptorsCols = 32, descriptorsType = 0,
    )

    @Test
    fun `a copy is dropped, another look at a known spot shares its point, a new spot gets its own`() {
        val found = DetectedFeatures(
            floatArrayOf(321f, 320f, 322f, 321f, 570f, 320f),
            row(0) + row(-1) + row(0), 3, 32, 0,
        )
        val grown = CloseUpAppend.appendTilted(base, found, work, pinned = false)
        assertEquals(3, grown.descriptorsRows)
        assertEquals(base.points3d, grown.points3d.subList(3, 6))
        assertEquals(1f, grown.points3d[6], 1e-4f)
        assertArrayEquals(row(0) + row(-1) + row(0), grown.descriptorsData)
        assertTrue(base.isExtendedBy(grown))
    }

    @Test
    fun `nothing but copies leaves the Doodle as it was`() {
        val found = DetectedFeatures(floatArrayOf(320f, 321f), row(0), 1, 32, 0)
        assertSame(base, CloseUpAppend.appendTilted(base, found, work, pinned = false))
    }

    @Test
    fun `the tilted views and what they found survive a restart`() {
        val dir = folder.newFolder("p")
        val tilt = TiltedViews.Tilt(FloatArray(9) { it.toFloat() }, 100, 200)
        val job = CloseUpJob(1, 2, work.copy(tilts = listOf(tilt), perTilt = 40))
        PendingCloseUps.replace(dir, job)
        val found = DetectedFeatures(floatArrayOf(1f, 2f), row(3), 1, 32, 0)
        assertTrue(PendingCloseUps.checkpoint(dir, job.copy(next = 1, tilted = found)))
        val loaded = PendingCloseUps.load(dir)!!
        assertEquals(1, loaded.steps)
        assertEquals(40, loaded.work.perTilt)
        assertEquals(200, loaded.work.tilts.single().height)
        assertArrayEquals(tilt.toView, loaded.work.tilts.single().toView, 0f)
        assertArrayEquals(found.descriptorsData, loaded.tilted!!.descriptorsData)
    }
}
