package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
