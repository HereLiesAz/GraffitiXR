package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceOutlinePersistenceTest {
    private var stored: GraffitiProject? = null
    private val repo: ProjectRepository = mockk(relaxed = true) {
        coEvery { updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
            stored = firstArg<(GraffitiProject) -> GraffitiProject>()(requireNotNull(stored))
        }
    }
    private val square = floatArrayOf(0f, 0f, 2f, 0f, 2f, 1f, 0f, 1f)

    @Test
    fun `writes the outline into the project it was drawn in`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square))
        assertEquals(square.toList(), stored!!.surfaceOutline)
    }

    @Test
    fun `an empty outline clears a saved one`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList())
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", FloatArray(0)))
        assertTrue(stored!!.surfaceOutline.isEmpty())
    }

    @Test
    fun `an invalid shape is refused and nothing is written`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        val bowtie = floatArrayOf(0f, 0f, 1f, 1f, 1f, 0f, 0f, 1f)
        assertFalse(SurfaceOutlinePersistence.save(repo, "p", bowtie))
        assertTrue(stored!!.surfaceOutline.isEmpty())
    }

    @Test
    fun `a different current project is left alone and reported unsaved`() = runTest {
        stored = GraffitiProject(id = "q", name = "Other")
        assertFalse(SurfaceOutlinePersistence.save(repo, "p", square))
        assertTrue(stored!!.surfaceOutline.isEmpty())
    }

    @Test
    fun `a failed write is reported unsaved`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        coEvery { repo.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } throws java.io.IOException("disk full")
        assertFalse(SurfaceOutlinePersistence.save(repo, "p", square))
    }

    @Test
    fun `a session cancelled before the write lands is not persisted`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        assertFalse(SurfaceOutlinePersistence.save(repo, "p", square) { false })
        assertTrue(stored!!.surfaceOutline.isEmpty())
    }

    private val earthFrame = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0.5f, 1f, 2f)

    @Test
    fun `the earth-frame record is written with the outline`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, earthFrame))
        assertEquals(earthFrame.toList(), stored!!.surfaceOutlineEarthFrame)
    }

    @Test
    fun `no compass means no record, and a redrawn outline drops the old one`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList(), surfaceOutlineEarthFrame = earthFrame.toList())
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, null))
        assertTrue(stored!!.surfaceOutlineEarthFrame.isEmpty())
    }

    @Test
    fun `a record that is not a rotation is not stored`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall")
        val scaled = earthFrame.copyOf().also { it[0] = 2f }
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, scaled))
        assertTrue(stored!!.surfaceOutlineEarthFrame.isEmpty())
        assertEquals(square.toList(), stored!!.surfaceOutline)
    }

    @Test
    fun `clearing the outline clears its record`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList(), surfaceOutlineEarthFrame = earthFrame.toList())
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", FloatArray(0), earthFrame))
        assertTrue(stored!!.surfaceOutline.isEmpty())
        assertTrue(stored!!.surfaceOutlineEarthFrame.isEmpty())
    }

    @Test
    fun `a heal lands only on the outline it was computed for`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList())
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, earthFrame, expectedOutline = square.toList()))
        assertEquals(earthFrame.toList(), stored!!.surfaceOutlineEarthFrame)
    }

    @Test
    fun `a heal is dropped when the artist redrew the edges meanwhile`() = runTest {
        val redrawn = listOf(0f, 0f, 3f, 0f, 3f, 1f, 0f, 1f)
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = redrawn)
        assertFalse(SurfaceOutlinePersistence.save(repo, "p", square, earthFrame, expectedOutline = square.toList()))
        assertEquals(redrawn, stored!!.surfaceOutline)
        assertTrue(stored!!.surfaceOutlineEarthFrame.isEmpty())
    }

    // --- cloud anchor (EdgeCloudAnchor) ---------------------------------------------------------------

    private val cloud = EdgeCloudAnchor.Record("ua-1", 1_700_000_000_000L, 1)

    private fun withCloud() = GraffitiProject(
        id = "p", name = "Wall", surfaceOutline = square.toList(), surfaceOutlineEarthFrame = earthFrame.toList(),
        surfaceOutlineCloudAnchorId = "ua-1", surfaceOutlineCloudHostedAtMillis = cloud.hostedAtMillis, surfaceOutlineCloudTtlDays = 1,
    )

    @Test
    fun `a hosted cloud anchor is stored with the outline it was hosted for`() = runTest {
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList())
        assertTrue(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, square.toList()))
        assertEquals(cloud, SurfaceOutlinePersistence.storedCloudAnchor(stored))
    }

    @Test
    fun `a cloud anchor is dropped when the edges were redrawn or deleted while it was hosting`() = runTest {
        val redrawn = listOf(0f, 0f, 3f, 0f, 3f, 1f, 0f, 1f)
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = redrawn)
        assertFalse(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, square.toList()))
        assertNull(stored!!.surfaceOutlineCloudAnchorId)
        stored = GraffitiProject(id = "p", name = "Wall")
        assertFalse(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, square.toList()))
        assertFalse(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, emptyList()))
    }

    @Test
    fun `a cloud anchor is not written into another project or after the session ended`() = runTest {
        stored = GraffitiProject(id = "q", name = "Other", surfaceOutline = square.toList())
        assertFalse(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, square.toList()))
        stored = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square.toList())
        assertFalse(SurfaceOutlinePersistence.saveCloudAnchor(repo, "p", cloud, square.toList()) { false })
        assertNull(stored!!.surfaceOutlineCloudAnchorId)
    }

    @Test
    fun `redrawing or clearing the outline clears the cloud anchor with it`() = runTest {
        stored = withCloud()
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, earthFrame))
        assertNull(SurfaceOutlinePersistence.storedCloudAnchor(stored))
        assertEquals(0L, stored!!.surfaceOutlineCloudHostedAtMillis)
        assertEquals(0, stored!!.surfaceOutlineCloudTtlDays)
        stored = withCloud()
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", FloatArray(0)))
        assertNull(stored!!.surfaceOutlineCloudAnchorId)
    }

    @Test
    fun `a heal of the same edges keeps the cloud anchor`() = runTest {
        stored = withCloud()
        assertTrue(SurfaceOutlinePersistence.save(repo, "p", square, earthFrame, expectedOutline = square.toList(), keepCloudAnchor = true))
        assertEquals(cloud, SurfaceOutlinePersistence.storedCloudAnchor(stored))
    }

    @Test
    fun `a stored anchor without an outline is not offered`() {
        val p = GraffitiProject(id = "p", name = "Wall", surfaceOutlineCloudAnchorId = "x", surfaceOutlineCloudHostedAtMillis = 5L, surfaceOutlineCloudTtlDays = 1)
        assertNull(SurfaceOutlinePersistence.storedCloudAnchor(p))
        assertNull(SurfaceOutlinePersistence.storedCloudAnchor(null))
    }
}
