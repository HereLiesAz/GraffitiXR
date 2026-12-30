package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.Doodle
import com.hereliesaz.graffitixr.feature.ar.anchor.StandaloneFingerprintBuilder.DetectedFeatures
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.opencv.core.KeyPoint

/** The deferred close-ups: how they are kept on disk and added to the Doodle they were cut for. */
class CloseUpPendingTest {
    @get:Rule val folder = TemporaryFolder()

    // Camera at the origin looking down +z (CV), wall at z = 2; fx = fy = 500, centre (320, 320).
    private val work = DeferredCloseUps(
        views = listOf(CloseUpFeatures.View(1, 2, 3, 4, 4f)),
        perView = 30, superPoint = false, viewSide = 960,
        cvView = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
        intr = floatArrayOf(500f, 500f, 320f, 320f),
        planePoint = floatArrayOf(0f, 0f, 2f),
        planeNormal = floatArrayOf(0f, 0f, -1f),
    )

    private fun doodle(regions: ByteArray = ByteArray(0), pinned: ByteArray = ByteArray(0)) = Doodle(
        keypoints = listOf(KeyPoint(320f, 320f, 7f)),
        points3d = listOf(0f, 0f, 2f),
        descriptorsData = byteArrayOf(1, 2),
        descriptorsRows = 1, descriptorsCols = 2, descriptorsType = 0,
        regions = regions, pinned = pinned,
        captureHalfW = 1f, captureHalfH = 1f,
    )

    private val found = DetectedFeatures(floatArrayOf(570f, 320f), byteArrayOf(3, 4), 1, 2, 0)

    private fun job(base: Doodle = doodle()) =
        CloseUpJob(base.descriptorsRows, base.descriptorsData.contentHashCode(), work)

    @Test
    fun `appended rows follow the unchanged base and land on the wall`() {
        val base = doodle()
        val grown = CloseUpAppend.append(base, found, work, pinned = false)
        assertEquals(2, grown.descriptorsRows)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), grown.descriptorsData)
        assertEquals(1f, grown.points3d[3], 1e-4f)
        assertEquals(2f, grown.points3d[5], 1e-4f)
        assertTrue(CloseUpAppend.isExtension(base, grown))
        assertFalse(CloseUpAppend.isExtension(grown, base))
    }

    @Test
    fun `a partitioned, pinned Doodle stays indexed and is partitioned again`() {
        val grown = CloseUpAppend.append(doodle(regions = byteArrayOf(0), pinned = byteArrayOf(1)), found, work, pinned = true)
        assertEquals(2, grown.regions.size)
        assertArrayEquals(byteArrayOf(1, 1), grown.pinned)
        assertEquals(-1f, grown.captureHalfW, 0f)
    }

    @Test
    fun `features of another descriptor layout are not added`() {
        val base = doodle()
        val other = DetectedFeatures(floatArrayOf(570f, 320f), byteArrayOf(3, 4, 5), 1, 3, 0)
        assertSame(base, CloseUpAppend.append(base, other, work, pinned = false))
    }

    @Test
    fun `a job belongs only to the Doodle it was cut for`() {
        val base = doodle()
        val job = job(base)
        assertTrue(job.belongsTo(base))
        assertFalse(job.belongsTo(CloseUpAppend.append(base, found, work, pinned = false)))
        assertFalse(job.belongsTo(base.copy(descriptorsData = byteArrayOf(9, 9))))
        assertFalse(job.belongsTo(null))
    }

    @Test
    fun `a job and its progress survive a restart`() {
        val dir = folder.newFolder("p")
        PendingCloseUps.replace(dir, job())
        assertTrue(PendingCloseUps.checkpoint(dir, job().copy(next = 1, found = found)))
        val loaded = PendingCloseUps.load(dir)
        assertNotNull(loaded)
        assertEquals(1, loaded!!.next)
        assertEquals(work.views, loaded.work.views)
        assertArrayEquals(work.cvView, loaded.work.cvView, 0f)
        assertArrayEquals(found.descriptorsData, loaded.found!!.descriptorsData)
    }

    @Test
    fun `an old build cannot write over or remove a newer capture's job`() {
        val dir = folder.newFolder("p")
        val old = job()
        val newer = job(doodle().copy(descriptorsData = byteArrayOf(9, 9)))
        PendingCloseUps.replace(dir, newer)
        assertFalse(PendingCloseUps.checkpoint(dir, old.copy(next = 1)))
        PendingCloseUps.finish(dir, old)
        assertNotNull(PendingCloseUps.load(dir))
        PendingCloseUps.finish(dir, newer)
        assertNull(PendingCloseUps.load(dir))
    }

    @Test
    fun `a deleted project is not recreated`() {
        val dir = java.io.File(folder.root, "gone")
        PendingCloseUps.replace(dir, job())
        assertFalse(dir.exists())
    }
}
