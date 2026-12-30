package com.hereliesaz.graffitixr.data.repository

import android.content.Context
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.data.ProjectManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CyclicBarrier

class ProjectRepositoryImplTest {

    private val testDispatcher = StandardTestDispatcher()

    /** Makes the whole-object save echo its input, like the real one minus the merge/timestamp. */
    private fun echoSave(manager: ProjectManager) {
        coEvery { manager.saveProject(any(), any(), any(), any()) } coAnswers { secondArg<GraffitiProject>() }
    }

    @Test
    fun `failed persistence leaves the previously saved state intact`() = runTest {
        val manager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        echoSave(manager)
        repo.createProject(GraffitiProject(id = "saved", name = "Original"))
        coEvery { manager.saveProjectExact(context, any()) } throws java.io.IOException("Full")
        try {
            repo.updateProject { it.copy(name = "Unsaved") }
            org.junit.Assert.fail("Expected save failure")
        } catch (_: java.io.IOException) { }
        assertEquals("Original", repo.currentProject.value?.name)
    }

    @Test
    fun `whole-object update publishes the merged project that was persisted`() = runTest {
        val manager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        echoSave(manager)
        repo.createProject(GraffitiProject(id = "merged", name = "Wall"))
        val stale = GraffitiProject(id = "merged", name = "Renamed")
        val merged = stale.copy(arDesignHalfWidthM = 1.25f)
        coEvery { manager.loadProjectMetadata(context, "merged") } returns stale
        coEvery { manager.saveProject(context, stale) } returns merged
        repo.updateProject(stale)
        assertEquals(merged, repo.currentProject.value)
    }

    @Test
    fun `createProject publishes the project that was actually persisted`() = runTest {
        val manager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        val requested = GraffitiProject(id = "created", name = "Wall")
        val written = requested.copy(arDesignHalfWidthM = 2f, lastModified = 7L)
        coEvery { manager.saveProject(context, requested) } returns written
        repo.createProject(requested)
        assertEquals(written, repo.currentProject.value)
    }

    @Test
    fun `deletion waits for an active save and does not resurrect the project`() = runTest {
        val manager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        echoSave(manager)
        repo.createProject(GraffitiProject(id = "saved"))
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val finish = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { manager.saveProjectExact(context, any()) } coAnswers {
            started.complete(Unit)
            finish.await()
            secondArg<GraffitiProject>()
        }
        val save = async { repo.updateProject { it.copy(name = "Updated") } }
        started.await()
        val delete = async { repo.deleteProject("saved") }
        testScheduler.runCurrent()
        coVerify(exactly = 0) { manager.deleteProject(context, "saved") }
        finish.complete(Unit)
        save.await()
        delete.await()
        assertEquals(null, repo.currentProject.value)
    }

    @Test
    fun `createProject by name adds to state and calls manager`() = runTest(testDispatcher) {
        val mockManager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)

        val project = repo.createProject("Test Project")

        assertEquals("Test Project", project.name)
        coVerify { mockManager.saveProject(context, any(), any()) }
    }

    @Test
    fun `getProject calls manager and returns project`() = runTest(testDispatcher) {
        val mockManager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)

        val p = GraffitiProject(id = "none", name = "Test")
        coEvery { mockManager.loadProjectMetadata(context, any()) } returns p
        val result = repo.getProject("none")
        assertEquals(p, result)
    }

    @Test
    fun `deleteProject calls manager and updates state`() = runTest(testDispatcher) {
        val mockManager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)

        repo.deleteProject("1")
        coVerify { mockManager.deleteProject(context, "1") }
    }

    // --- updateProject(transform): the atomic read-modify-write ---

    /** A manager whose exact save returns its input, like the real one minus the timestamp. */
    private fun echoingManager(): ProjectManager = mockk<ProjectManager>(relaxed = true).also { m ->
        coEvery { m.saveProjectExact(any(), any()) } coAnswers { secondArg<GraffitiProject>() }
        echoSave(m)
    }

    @Test
    fun `transform update publishes the project the exact save returned`() = runTest {
        val manager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        echoSave(manager)
        repo.createProject(GraffitiProject(id = "stamped", name = "Wall"))
        coEvery { manager.saveProjectExact(context, any()) } coAnswers {
            secondArg<GraffitiProject>().copy(lastModified = 42L)
        }
        repo.updateProject { it.copy(name = "Renamed") }
        assertEquals("Renamed", repo.currentProject.value?.name)
        assertEquals(42L, repo.currentProject.value?.lastModified)
    }

    @Test
    fun `updateProject transform applies to and persists the current project`() = runTest(testDispatcher) {
        val mockManager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)
        repo.createProject(GraffitiProject(id = "p1", name = "Base"))

        repo.updateProject { current -> current.copy(name = "Merged", progressPercentage = 0.5f) }

        // The IN-MEMORY state reflects the transform...
        assertEquals("Merged", repo.currentProject.value?.name)
        assertEquals(0.5f, repo.currentProject.value?.progressPercentage)
        // ...and what actually got PERSISTED is the transformed project, not the pre-transform one.
        coVerify {
            mockManager.saveProjectExact(
                context,
                match<GraffitiProject> { it.name == "Merged" && it.progressPercentage == 0.5f },
            )
        }
    }

    @Test
    fun `updateProject transform is a no-op when there is no current project`() = runTest(testDispatcher) {
        val mockManager = mockk<ProjectManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)
        // No createProject/loadProject call — currentProject stays null.

        repo.updateProject { current -> current.copy(name = "Should never apply") }

        assertEquals(null, repo.currentProject.value)
        coVerify(exactly = 0) { mockManager.saveProjectExact(context, any()) }
    }

    /**
     * The property "atomic" is supposed to guarantee: two writers transforming NON-overlapping
     * fields concurrently must both land in the final state — neither read-modify-write may clobber
     * the other. `updateProject(transform)` gets this not from a CAS loop but from `saveMutex`: the
     * whole read-current / apply-transform / persist / publish sequence runs serialized under the
     * mutex, so a second writer's transform always sees the first writer's already-published result
     * (see the comments on `ProjectRepositoryImpl.updateProject`).
     *
     * Uses real OS threads (not the deterministic test dispatcher) released simultaneously by a
     * [CyclicBarrier], so a naive non-atomic "read current, compute copy, write current" would
     * actually be able to race and silently drop one side's change.
     */
    @Test
    fun `updateProject transform merges concurrent non-overlapping writes without losing either`() {
        val mockManager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)
        runBlocking { repo.createProject(GraffitiProject(id = "race", name = "Base")) }

        val barrier = CyclicBarrier(2)
        val threadA = Thread {
            barrier.await()
            runBlocking { repo.updateProject { current -> current.copy(name = "FromA") } }
        }
        val threadB = Thread {
            barrier.await()
            runBlocking { repo.updateProject { current -> current.copy(progressPercentage = 0.77f) } }
        }
        threadA.start()
        threadB.start()
        threadA.join(5_000)
        threadB.join(5_000)

        val final = repo.currentProject.value
        assertEquals("FromA", final?.name)
        assertEquals(0.77f, final?.progressPercentage ?: -1f, 0.0001f)
    }

    /**
     * A higher-volume version of the above: many concurrent transforms each append ONE unique
     * refinement path (a non-overlapping, additive field). If the merge ever dropped an update, the
     * final list would be shorter than the number of writers — this asserts none are lost.
     */
    @Test
    fun `updateProject transform under heavy concurrency loses no writes`() {
        val mockManager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, mockManager)
        runBlocking { repo.createProject(GraffitiProject(id = "race-many", name = "Base")) }

        val writerCount = 40
        val barrier = CyclicBarrier(writerCount)
        val threads = (0 until writerCount).map { i ->
            Thread {
                barrier.await()
                runBlocking {
                    repo.updateProject { current ->
                        current.copy(drawingPaths = current.drawingPaths + listOf(listOf(i.toFloat() to i.toFloat())))
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(10_000) }

        val final = repo.currentProject.value
        assertEquals(writerCount, final?.drawingPaths?.size)
        // Every writer's distinct path made it in exactly once.
        val firstXs = final?.drawingPaths?.map { it.first().first }?.toSet()
        assertTrue(firstXs?.size == writerCount)
    }

    @Test
    fun `whole-object update of a deleted project does not recreate it`() = runTest {
        val manager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        coEvery { manager.loadProjectMetadata(context, "gone") } returns null

        repo.updateProject(GraffitiProject(id = "gone"))

        coVerify(exactly = 0) { manager.saveProject(any(), any(), any(), any()) }
    }

    @Test
    fun `stale whole-object update keeps newer edits and takes the session wall map`() = runTest {
        val manager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        val stored = GraffitiProject(id = "a", name = "Renamed", lastModified = 20L, progressPercentage = 0.5f)
        val snapshot = GraffitiProject(id = "a", name = "Old", lastModified = 10L, paintGrid = "grid")
        coEvery { manager.loadProjectMetadata(context, "a") } returns stored

        repo.updateProject(snapshot)

        coVerify { manager.saveProject(context, stored.copy(paintGrid = "grid")) }
    }

    @Test
    fun `a failed delete is reported and still closes the project`() = runTest {
        val manager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)
        repo.createProject(GraffitiProject(id = "stuck"))
        io.mockk.every { manager.deleteProject(context, "stuck") } throws java.io.IOException("busy")

        try {
            repo.deleteProject("stuck")
            org.junit.Assert.fail("Expected the delete failure")
        } catch (_: java.io.IOException) { }

        assertEquals(null, repo.currentProject.value)
    }

    @Test
    fun `the library is rescanned only while someone collects it`() = runTest {
        val manager = echoingManager()
        val context = mockk<Context>(relaxed = true)
        val repo = ProjectRepositoryImpl(context, manager)

        repo.createProject(GraffitiProject(id = "quiet"))

        io.mockk.verify(exactly = 0) { manager.getProjectList(any()) }
    }

    @Test
    fun `saveArtifact rejects unsafe ids and does not recreate deleted projects`() = runTest {
        val temp = java.io.File(
            System.getProperty("java.io.tmpdir"),
            "graffitixr_repo_path_test_${java.util.UUID.randomUUID()}",
        ).apply {
            deleteRecursively()
            mkdirs()
        }
        val context = mockk<Context>()
        every { context.filesDir } returns temp
        val provider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>(relaxed = true)
        val manager = ProjectManager(context, com.hereliesaz.graffitixr.data.DefaultUriProvider(), provider)
        val repo = ProjectRepositoryImpl(context, manager)
        try {
            try {
                repo.saveArtifact("../outside", "payload.bin", byteArrayOf(1))
                org.junit.Assert.fail("Expected unsafe project id to be rejected")
            } catch (_: IllegalArgumentException) { }
            assertTrue(!java.io.File(temp, "outside").exists())

            repo.createProject(GraffitiProject(id = "safe_project"))
            val artifact = repo.saveArtifact("safe_project", "payload.bin", byteArrayOf(2, 3))
            assertTrue(java.io.File(artifact).readBytes().contentEquals(byteArrayOf(2, 3)))
            repo.deleteProject("safe_project")
            try {
                repo.saveArtifact("safe_project", "payload.bin", byteArrayOf(1))
                org.junit.Assert.fail("Expected deleted project write to be rejected")
            } catch (_: IllegalStateException) { }
            assertTrue(!java.io.File(temp, "projects/safe_project").exists())
        } finally {
            temp.deleteRecursively()
        }
    }

}
