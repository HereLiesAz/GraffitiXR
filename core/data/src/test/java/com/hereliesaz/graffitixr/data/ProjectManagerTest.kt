package com.hereliesaz.graffitixr.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.hereliesaz.graffitixr.common.model.CaptureEnvironment
import com.hereliesaz.graffitixr.common.model.DeviceAttitude
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.common.model.LocationFix
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Exercises project files with real Android URI parsing, including serialized URI round trips. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProjectManagerTest {

    private lateinit var mockContext: Context
    private lateinit var tempFilesDir: File
    private lateinit var uriProvider: UriProvider
    private lateinit var manager: ProjectManager

    @Before
    fun setup() {
        tempFilesDir = File(System.getProperty("java.io.tmpdir"), "graffitixr_test_files")
        tempFilesDir.mkdirs()

        mockContext = mockk()
        every { mockContext.filesDir } returns tempFilesDir
        every { mockContext.cacheDir } returns File(tempFilesDir, "cache").also { it.mkdirs() }

        uriProvider = DefaultUriProvider()
        val projectRepositoryProvider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>(relaxed = true)
        // A relaxed Provider<T> returns an erased Object from get(), which fails the cast at the call
        // site; stub it so paths that reach the repository (spectator load) actually complete.
        every { projectRepositoryProvider.get() } returns
            mockk<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>(relaxed = true)
        manager = ProjectManager(mockContext, uriProvider, projectRepositoryProvider)
    }

    @After
    fun teardown() {
        tempFilesDir.deleteRecursively()
    }

    @Test
    fun `importing the same id preserves the existing project`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "same", name = "Current work"))
        val imported = importZip(zipOf("project.json" to projectJson("same")))
        assertTrue(imported != null && imported.id != "same")
        assertEquals("Current work", manager.loadProjectMetadata(mockContext, "same")?.name)
        assertTrue(File(tempFilesDir, "projects/${imported!!.id}/project.json").exists())
    }

    @Test
    fun `import rewrites sender image paths to local project assets`() = runTest {
        val manifest = """{"id":"portable","name":"Wall","design":{"uri":"file:///sender/files/projects/portable/design.png"}}""".toByteArray()
        val imported = importZip(zipOf("project.json" to manifest, "design.png" to byteArrayOf(1, 2)))
        assertEquals(
            File(tempFilesDir, "projects/portable/design.png").canonicalFile,
            imported?.design?.uri?.path?.let { File(it).canonicalFile },
        )
        assertEquals(imported?.design?.uri.toString(), manager.loadProjectMetadata(mockContext, "portable")?.design?.uri.toString())
    }

    @Test
    fun `duplicate id import relocates all stencil sheets with their project`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "stencil", name = "Existing"))
        val manifest = (
            """{"id":"stencil","name":"Imported","design":{"uri":""" +
                """"file:///sender/files/projects/stencil/design.png","isStencil":true,"stencilSheets":[""" +
                """{"name":"Base","uri":"file:///sender/files/projects/stencil/stencil_001.png","color":4278190080,"visible":true},""" +
                """{"name":"Top","uri":"file:///sender/files/projects/stencil/stencil_002.png","color":4294967295,"visible":false}]}}"""
        ).toByteArray()
        val imported = importZip(
            zipOf(
                "project.json" to manifest,
                "design.png" to byteArrayOf(0),
                "stencil_001.png" to byteArrayOf(1),
                "stencil_002.png" to byteArrayOf(2),
            ),
        )
        assertNotNull(imported)
        assertTrue(imported!!.id != "stencil")
        val sheets = requireNotNull(imported.design).stencilSheets
        assertEquals(listOf("Base", "Top"), sheets.map { it.name })
        assertEquals(listOf(true, false), sheets.map { it.visible })
        assertEquals(
            listOf("stencil_001.png", "stencil_002.png"),
            sheets.map { File(Uri.parse(it.uri).path!!).name },
        )
        sheets.forEach { sheet ->
            val file = File(requireNotNull(Uri.parse(sheet.uri).path))
            assertTrue(file.exists())
            assertEquals("projects/${imported.id}", file.parentFile.parentFile.name + "/" + file.parentFile.name)
        }
        assertEquals(sheets, manager.loadProjectMetadata(mockContext, imported.id)?.design?.stencilSheets)
    }

    @Test
    fun `a kept original moves with its project, and a missing one is only dropped`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "large", name = "Existing"))
        val manifest = (
            """{"id":"large","name":"Imported","design":{"uri":"file:///sender/files/projects/large/design.png",""" +
                """"originalUri":"file:///sender/files/projects/large/design_1_full"}}"""
        ).toByteArray()
        val whole = requireNotNull(
            importZip(
                zipOf("project.json" to manifest, "design.png" to byteArrayOf(0), "design_1_full" to byteArrayOf(9)),
            ),
        )
        val original = File(requireNotNull(whole.design?.originalUri?.path))
        assertEquals("design_1_full", original.name)
        assertEquals(whole.id, original.parentFile.name)
        assertTrue(original.exists())

        val without = requireNotNull(importZip(zipOf("project.json" to manifest, "design.png" to byteArrayOf(0))))
        assertNotNull(without.design)
        assertEquals(null, without.design?.originalUri)
    }

    @Test
    fun `getProjectList returns empty list when directory is missing or empty`() = runTest {
        val list = manager.getProjectList(mockContext)
        assertTrue(list.isEmpty())
    }

    @Test
    fun `saveProject and loadProjectMetadata works correctly`() = runTest {
        val project = GraffitiProject(id = "test_project", name = "My Test Art")
        manager.saveProject(mockContext, project)

        val list = manager.getProjectList(mockContext)
        assertEquals(1, list.size)
        assertEquals("test_project", list[0])

        val loaded = manager.loadProjectMetadata(mockContext, "test_project")
        assertEquals("My Test Art", loaded?.name)
    }

    @Test
    fun `deleteProject removes directory`() = runTest {
        val project = GraffitiProject(id = "del_project", name = "To Be Deleted")
        manager.saveProject(mockContext, project)
        assertTrue(File(tempFilesDir, "projects/del_project").exists())

        manager.deleteProject(mockContext, "del_project")
        assertFalse(File(tempFilesDir, "projects/del_project").exists())
    }

    @Test
    fun `deleteProject removes versioned SphereSLAM reference with project directory`() = runTest {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        manager.saveProject(mockContext, GraffitiProject(id = "delete_slam", name = "Wall"))
        val uri = manager.saveSphereSlamReference(mockContext, "delete_slam", bitmap)
        val file = File(requireNotNull(uri.path))
        assertTrue(file.exists())

        manager.deleteProject(mockContext, "delete_slam")

        assertFalse(file.exists())
        assertFalse(File(tempFilesDir, "projects/delete_slam").exists())
    }

    @Test
    fun `importProjectFromUri fails gracefully on bad URI`() = runTest {
        val mockUri = Uri.parse("content://test/project.gxr")
        val mockResolver = mockk<android.content.ContentResolver>()

        every { mockContext.contentResolver } returns mockResolver
        every { mockResolver.openInputStream(any()) } returns null

        val result = manager.importProjectFromUri(mockContext, mockUri)
        assertNull(result)
    }

    // --- Zip-Slip / hostile-archive hardening ---

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(java.util.zip.ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun projectJson(id: String) = """{"id":"$id","name":"evil"}""".toByteArray()

    private suspend fun importZip(zipBytes: ByteArray): GraffitiProject? {
        val mockUri = Uri.parse("content://test/project.gxr")
        val mockResolver = mockk<android.content.ContentResolver>()
        every { mockContext.contentResolver } returns mockResolver
        // A fresh stream per open: the import pre-scans the archive's expanded size, then extracts it.
        every { mockResolver.openInputStream(any()) } answers { zipBytes.inputStream() }
        return manager.importProjectFromUri(mockContext, mockUri)
    }

    @Test
    fun `import skips zip entries that escape the project directory`() = runTest {
        val evilTarget = File(tempFilesDir.parentFile, "gxr_zip_slip_escape.txt")
        evilTarget.delete()
        // Entry names get their first path segment stripped on import, so both hostile shapes
        // must be caught: a "../" chain surviving the strip, nested under a decoy segment.
        val depth = "../".repeat(6)
        val zip = zipOf(
            "project.json" to projectJson("safe_project"),
            "x/$depth${evilTarget.name}" to "pwned".toByteArray(),
            "innocent.png" to byteArrayOf(1, 2, 3),
        )

        val result = importZip(zip)

        assertFalse("hostile entry must not be written outside filesDir", evilTarget.exists())
        // The import itself succeeds minus the hostile entry.
        assertEquals("safe_project", result?.id)
        assertTrue(File(tempFilesDir, "projects/safe_project/innocent.png").exists())
        assertFalse(
            File(tempFilesDir, "projects/safe_project").walkTopDown().any { it.name == evilTarget.name },
        )
    }

    @Test
    fun `import rejects archives with a path-traversal project id`() = runTest {
        val result = importZip(zipOf("project.json" to projectJson("../escape")))
        assertNull("hostile project.id must reject the whole import", result)
        assertFalse(File(tempFilesDir, "escape").exists())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `loadAsSpectator skips escaping entries and rejects hostile ids`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val evilTarget = File(tempFilesDir.parentFile, "gxr_spectator_escape.txt")
            evilTarget.delete()

            // Hostile id: nothing may be created for it.
            manager.loadAsSpectator(zipOf("project.json" to projectJson("../spec_escape")))
            assertFalse(File(tempFilesDir, "spec_escape").exists())

            // Escaping entry: skipped, rest of the project loads. Spectator zips keep raw entry
            // names (no first-segment strip), so a bare "../" chain is the attack shape here.
            val depth = "../".repeat(6)
            manager.loadAsSpectator(
                zipOf(
                    "project.json" to projectJson("spec_safe"),
                    "$depth${evilTarget.name}" to "pwned".toByteArray(),
                    "layer.png" to byteArrayOf(7),
                ),
            )
            assertFalse(evilTarget.exists())
            assertTrue(File(tempFilesDir, "projects/coop_spec_safe/layer.png").exists())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `loadAsSpectator never overwrites a local project with the host's id`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val local = File(tempFilesDir, "projects/shared_wall").also { it.mkdirs() }
            File(local, "layer.png").writeBytes(byteArrayOf(1))
            val ok = manager.loadAsSpectator(
                zipOf("project.json" to projectJson("shared_wall"), "layer.png" to byteArrayOf(9)),
            )
            assertTrue("spectator load should succeed", ok)
            assertTrue(
                "local project was overwritten",
                File(local, "layer.png").readBytes().contentEquals(byteArrayOf(1)),
            )
            assertTrue(
                "spectator copy missing",
                File(tempFilesDir, "projects/coop_shared_wall/layer.png").exists(),
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `loadProjectMetadata does not write the migrated project back to disk`() = runTest {
        // A "legacy" project: non-default legacyVisuals triggers the in-memory migration.
        val projectDir = File(tempFilesDir, "projects/legacy_project").also { it.mkdirs() }
        val legacyJson = """{"id":"legacy_project","name":"Old","legacyVisuals":{"scale":2.0}}"""
        val projectFile = File(projectDir, "project.json")
        projectFile.writeText(legacyJson)

        val metadata = manager.loadProjectMetadata(mockContext, "legacy_project")

        assertEquals("legacy_project", metadata?.id)
        // Read path must be side-effect free: bytes on disk untouched.
        assertEquals(legacyJson, projectFile.readText())
    }

    // --- NaN sentinel serialization (CaptureEnvironment) ---

    @Test
    fun `saveProject does not throw when captureEnvironment has NaN sentinel fields`() = runTest {
        // GPS very often has a fix but no bearing/speed (a user standing still) — those default to
        // Float.NaN (see LocationFix), and DeviceAttitude's azimuth/pitch/roll do the same when no
        // absolute heading is available. kotlinx.serialization throws on a non-finite float unless
        // the Json is configured for it — this must not crash an entirely ordinary capture.
        val env = CaptureEnvironment(
            location = LocationFix(latitude = 40.0, longitude = -74.0), // bearingDeg/speedMps -> NaN
            attitude = DeviceAttitude(), // azimuthDeg/pitchDeg/rollDeg -> NaN
        )
        val project = GraffitiProject(id = "nan_project", name = "NaN test", captureEnvironment = env)

        // Must not throw.
        manager.saveProject(mockContext, project)

        val loaded = manager.loadProjectMetadata(mockContext, "nan_project")
        assertEquals(40.0, loaded?.captureEnvironment?.location?.latitude ?: 0.0, 0.0)
        assertTrue(loaded?.captureEnvironment?.location?.bearingDeg?.isNaN() == true)
        assertTrue(loaded?.captureEnvironment?.location?.speedMps?.isNaN() == true)
        assertTrue(loaded?.captureEnvironment?.attitude?.azimuthDeg?.isNaN() == true)
    }

    // --- Target image pruning (unbounded growth) ---

    @Test
    fun `saveProject prunes target images beyond the cap and deletes their files`() = runTest {
        val projectRepositoryProvider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>(relaxed = true)
        val pruningManager = ProjectManager(mockContext, uriProvider, projectRepositoryProvider)
        val bitmap = mockk<Bitmap>(relaxed = true) {
            // A working encoder: writePngAtomically refuses a bitmap whose compress() reports failure.
            every { compress(any(), any(), any()) } returns true
        }

        var project = GraffitiProject(id = "many_targets", name = "Many targets")
        // One capture at a time, as the real capture flow does — 35 captures against a cap of 30.
        repeat(35) {
            pruningManager.saveProject(mockContext, project, doodleImages = listOf(bitmap))
            project = pruningManager.loadProjectMetadata(mockContext, "many_targets")!!
        }

        assertEquals(30, project.doodleImageUris.size)
        // Nothing beyond the cap remains on disk — pruned entries are deleted, not merely dropped
        // from the list.
        val doodleFiles = File(tempFilesDir, "projects/many_targets").listFiles { f -> f.name.startsWith("target_") }
        assertEquals(30, doodleFiles?.size ?: -1)
    }

    @Test
    fun `appendDoodleImage prunes the list but leaves the files to the caller's commit`() = runTest {
        val projectRepositoryProvider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>(relaxed = true)
        val pruningManager = ProjectManager(mockContext, uriProvider, projectRepositoryProvider)
        val bitmap = mockk<Bitmap>(relaxed = true) {
            // A working encoder: writePngAtomically refuses a bitmap whose compress() reports failure.
            every { compress(any(), any(), any()) } returns true
        }

        var uris = emptyList<Uri>()
        val dropped = mutableListOf<Uri>()
        repeat(35) {
            val next = pruningManager.appendDoodleImage(mockContext, "capture_only", uris, bitmap)
            dropped += uris - next.toSet()
            uris = next
        }

        assertEquals(30, uris.size)
        assertEquals(5, dropped.size)
        // Pure file IO: appendDoodleImage must never create project.json.
        assertFalse(File(tempFilesDir, "projects/capture_only/project.json").exists())
        fun doodleFiles() = File(tempFilesDir, "projects/capture_only").listFiles { f -> f.name.startsWith("target_") }?.size
        // A dropped file is still referenced until the caller commits the list: nothing deleted yet.
        assertEquals(35, doodleFiles())
        pruningManager.deleteDoodleImages(dropped)
        assertEquals(30, doodleFiles())
    }

    @Test
    fun `a Link snapshot carries no location`() {
        val gps = com.hereliesaz.graffitixr.common.model.GpsData(29.95, -90.07, 2.0, 5f, 1L)
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "located",
            gpsData = gps,
            geoAnchor = listOf(29.95, -90.07, 2.0),
            captureEnvironment = com.hereliesaz.graffitixr.common.model.CaptureEnvironment(
                location = com.hereliesaz.graffitixr.common.model.LocationFix(29.95, -90.07),
            ),
            calibrationSnapshots = listOf(
                com.hereliesaz.graffitixr.common.model.CalibrationSnapshot(gps, null, null, 1L),
            ),
        )
        val shared = manager.withoutLocation(project)
        assertEquals(null, shared.gpsData)
        assertEquals(emptyList<Double>(), shared.geoAnchor)
        assertEquals(null, shared.captureEnvironment?.location)
        assertEquals(null, shared.calibrationSnapshots.single().gpsData)
        assertEquals("located", shared.id)
    }

    @Test
    fun `appendDoodleImage never prunes the ARCore capture photo`() = runTest {
        val projectRepositoryProvider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>(relaxed = true)
        val pruningManager = ProjectManager(mockContext, uriProvider, projectRepositoryProvider)
        val bitmap = mockk<Bitmap>(relaxed = true) {
            every { compress(any(), any(), any()) } returns true
        }
        var uris = pruningManager.appendDoodleImage(mockContext, "keep_capture", emptyList(), bitmap)
        val capture = uris.single()
        repeat(40) {
            uris = pruningManager.appendDoodleImage(mockContext, "keep_capture", uris, bitmap, keep = capture)
        }
        assertEquals(30, uris.size)
        assertEquals(capture, uris.first())
    }


    // --- Standalone SphereSLAM reference persistence ---

    @Test
    fun `SphereSLAM reference writes are versioned and cleanup is project scoped`() = runTest {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

        val first = manager.saveSphereSlamReference(mockContext, "slam_project", bitmap)
        val second = manager.saveSphereSlamReference(mockContext, "slam_project", bitmap)

        val firstFile = File(requireNotNull(first.path))
        val secondFile = File(requireNotNull(second.path))
        assertTrue(firstFile.name.startsWith("sphereslam_reference_"))
        assertTrue(firstFile.name.endsWith(".png"))
        assertTrue(secondFile.name.startsWith("sphereslam_reference_"))
        assertTrue(firstFile.name != secondFile.name)
        assertTrue(firstFile.exists())
        assertTrue(secondFile.exists())

        manager.deleteSphereSlamReference(mockContext, "slam_project", first)
        assertFalse(firstFile.exists())
        assertTrue(secondFile.exists())

        val outside = File(tempFilesDir, "sphereslam_reference_outside.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        manager.deleteSphereSlamReference(mockContext, "slam_project", Uri.fromFile(outside))
        assertTrue("cleanup must not escape the project directory", outside.exists())
    }

    @Test
    fun `SphereSLAM cleanup accepts the legacy fixed reference filename`() = runTest {
        val root = File(tempFilesDir, "projects/legacy_slam").also { it.mkdirs() }
        val legacy = File(root, "sphereslam_reference.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }

        manager.deleteSphereSlamReference(mockContext, "legacy_slam", Uri.fromFile(legacy))

        assertFalse(legacy.exists())
    }

    @Test
    fun `stale whole-object save keeps the measured wall width`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "ww", name = "Wall", wallWidthMeters = 6.4f))
        manager.saveProject(mockContext, GraffitiProject(id = "ww", name = "Renamed"))
        assertEquals(6.4f, manager.loadProjectMetadata(mockContext, "ww")?.wallWidthMeters ?: 0f, 0f)
    }

    @Test
    fun `stale whole-object save keeps the step progress`() = runTest {
        val plan = com.hereliesaz.graffitixr.common.model.StepPlan(current = 2, done = setOf(0, 1), on = true)
        manager.saveProject(mockContext, GraffitiProject(id = "steps", name = "Wall", stepPlan = plan))
        manager.saveProject(mockContext, GraffitiProject(id = "steps", name = "Renamed"))
        assertEquals(plan, manager.loadProjectMetadata(mockContext, "steps")?.stepPlan)
    }

    @Test
    fun `import keeps the step progress and an old project has none`() = runTest {
        val manifest = """{"id":"planned","name":"Wall","stepPlan":{"current":1,"done":[0],"coverUnder":false}}"""
        val imported = importZip(zipOf("project.json" to manifest.toByteArray()))
        assertEquals(setOf(0), imported?.stepPlan?.done)
        assertEquals(1, manager.loadProjectMetadata(mockContext, "planned")?.stepPlan?.current)
        assertNull(importZip(zipOf("project.json" to projectJson("unplanned")))?.stepPlan)
    }

    @Test
    fun `stale whole-object save does not undo the Doodle's close-ups`() = runTest {
        fun doodle(rows: Int) = com.hereliesaz.graffitixr.common.model.Doodle(
            keypoints = emptyList(),
            points3d = List(rows * 3) { it.toFloat() },
            descriptorsData = ByteArray(rows * 2) { it.toByte() },
            descriptorsRows = rows, descriptorsCols = 2, descriptorsType = 0,
        )
        manager.saveProject(mockContext, GraffitiProject(id = "grown", name = "Wall", doodle = doodle(3)))
        manager.saveProject(mockContext, GraffitiProject(id = "grown", name = "Renamed", doodle = doodle(2)))
        assertEquals(3, manager.loadProjectMetadata(mockContext, "grown")?.doodle?.descriptorsRows)
    }

    @Test
    fun `exact save can clear the wall width`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "ww_clear", name = "Wall", wallWidthMeters = 3f))
        manager.saveProjectExact(mockContext, GraffitiProject(id = "ww_clear", name = "Wall"))
        assertNull(manager.loadProjectMetadata(mockContext, "ww_clear")?.wallWidthMeters)
    }

    @Test
    fun `stale whole-object save keeps the outline's earth frame, an exact save can clear it`() = runTest {
        val outline = listOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)
        val frame = listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0.5f, 1f, 2f)
        manager.saveProject(
            mockContext,
            GraffitiProject(id = "sof", name = "Wall", surfaceOutline = outline, surfaceOutlineEarthFrame = frame),
        )
        manager.saveProject(mockContext, GraffitiProject(id = "sof", name = "Renamed"))
        val kept = manager.loadProjectMetadata(mockContext, "sof")
        assertEquals(outline, kept?.surfaceOutline)
        assertEquals(frame, kept?.surfaceOutlineEarthFrame)
        manager.saveProjectExact(mockContext, GraffitiProject(id = "sof", name = "Wall", surfaceOutline = outline))
        assertEquals(emptyList<Float>(), manager.loadProjectMetadata(mockContext, "sof")?.surfaceOutlineEarthFrame)
    }

    @Test
    fun `stale whole-object save keeps the outline's cloud anchor triple, an exact save can clear it`() = runTest {
        val outline = listOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)
        manager.saveProject(
            mockContext,
            GraffitiProject(
                id = "sca", name = "Wall", surfaceOutline = outline,
                surfaceOutlineCloudAnchorId = "ua-9", surfaceOutlineCloudHostedAtMillis = 1_700_000_000_000L, surfaceOutlineCloudTtlDays = 365,
            ),
        )
        manager.saveProject(mockContext, GraffitiProject(id = "sca", name = "Renamed"))
        val kept = manager.loadProjectMetadata(mockContext, "sca")
        assertEquals("ua-9", kept?.surfaceOutlineCloudAnchorId)
        assertEquals(1_700_000_000_000L, kept?.surfaceOutlineCloudHostedAtMillis)
        assertEquals(365, kept?.surfaceOutlineCloudTtlDays)
        // A newer writer's own anchor replaces the stored one, all three fields together.
        manager.saveProject(
            mockContext,
            GraffitiProject(id = "sca", name = "Renamed", surfaceOutlineCloudAnchorId = "ua-10", surfaceOutlineCloudHostedAtMillis = 5L, surfaceOutlineCloudTtlDays = 1),
        )
        val replaced = manager.loadProjectMetadata(mockContext, "sca")
        assertEquals("ua-10", replaced?.surfaceOutlineCloudAnchorId)
        assertEquals(5L, replaced?.surfaceOutlineCloudHostedAtMillis)
        assertEquals(1, replaced?.surfaceOutlineCloudTtlDays)
        manager.saveProjectExact(mockContext, GraffitiProject(id = "sca", name = "Wall", surfaceOutline = outline))
        val cleared = manager.loadProjectMetadata(mockContext, "sca")
        assertNull(cleared?.surfaceOutlineCloudAnchorId)
        assertEquals(0, cleared?.surfaceOutlineCloudTtlDays)
    }

    @Test
    fun `stale whole-object save keeps the surface outline`() = runTest {
        val outline = listOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)
        manager.saveProject(mockContext, GraffitiProject(id = "so", name = "Wall", surfaceOutline = outline))
        manager.saveProject(mockContext, GraffitiProject(id = "so", name = "Renamed"))
        assertEquals(outline, manager.loadProjectMetadata(mockContext, "so")?.surfaceOutline)
    }

    @Test
    fun `exact save can clear the surface outline`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "so_clear", name = "Wall",
            surfaceOutline = listOf(0f, 0f, 4f, 0f, 4f, 3f)))
        manager.saveProjectExact(mockContext, GraffitiProject(id = "so_clear", name = "Wall"))
        assertEquals(emptyList<Float>(), manager.loadProjectMetadata(mockContext, "so_clear")?.surfaceOutline)
    }

    private fun doodle(rows: Int) = com.hereliesaz.graffitixr.common.model.Doodle(
        keypoints = emptyList(), points3d = emptyList(), descriptorsData = ByteArray(rows),
        descriptorsRows = rows, descriptorsCols = 1, descriptorsType = 0,
    )

    @Test
    fun `stale save carrying the saved doodle still preserves the other fields`() = runTest {
        val reference = Uri.fromFile(File(tempFilesDir, "projects/fp_stale/sphereslam_reference_a.png"))
        manager.saveProjectExact(
            mockContext,
            GraffitiProject(
                id = "fp_stale", name = "Wall", doodle = doodle(2),
                wallWidthMeters = 4.2f, cloudAnchorId = "anchor-1", sphereSlamReferenceUri = reference,
            ),
        )
        // A snapshot holding the target but taken before the other fields were written.
        manager.saveProject(mockContext, GraffitiProject(id = "fp_stale", name = "Renamed", doodle = doodle(2)))
        val loaded = manager.loadProjectMetadata(mockContext, "fp_stale")
        assertEquals(4.2f, loaded?.wallWidthMeters ?: 0f, 0f)
        assertEquals("anchor-1", loaded?.cloudAnchorId)
        assertEquals(reference, loaded?.sphereSlamReferenceUri)
        assertEquals("Renamed", loaded?.name)
    }

    @Test
    fun `a new doodle replaces the old target's frame state but keeps frame-independent fields`() = runTest {
        val reference = Uri.fromFile(File(tempFilesDir, "projects/fp_new/sphereslam_reference_a.png"))
        manager.saveProjectExact(
            mockContext,
            GraffitiProject(
                id = "fp_new", name = "Wall", doodle = doodle(2),
                doodleIntrinsics = listOf(1f, 2f, 3f, 4f),
                wallWidthMeters = 4.2f, cloudAnchorId = "anchor-1", sphereSlamReferenceUri = reference,
            ),
        )
        manager.saveProject(mockContext, GraffitiProject(id = "fp_new", name = "Wall", doodle = doodle(3)))
        val loaded = manager.loadProjectMetadata(mockContext, "fp_new")
        assertEquals(doodle(3), loaded?.doodle)
        // State expressed in the old target's frame must not be grafted onto the new one.
        assertTrue(loaded?.doodleIntrinsics.isNullOrEmpty())
        assertNull(loaded?.cloudAnchorId)
        // The wall width and SphereSLAM's own page are not tied to the AR target.
        assertEquals(4.2f, loaded?.wallWidthMeters ?: 0f, 0f)
        assertEquals(reference, loaded?.sphereSlamReferenceUri)
    }

    @Test
    fun `legacy project has no wall width`() = runTest {
        val projectDir = File(tempFilesDir, "projects/pre_ww").also { it.mkdirs() }
        File(projectDir, "project.json").writeText("""{"id":"pre_ww","name":"Old"}""")
        assertNull(manager.loadProjectMetadata(mockContext, "pre_ww")?.wallWidthMeters)
    }

    @Test
    fun `hybrid KPM page round-trips bit-exact`() = runTest {
        val luma = ByteArray(6 * 4) { (it * 37).toByte() }
        val uri = manager.saveHybridKpmPage(mockContext, "hyb_rt", luma)
        assertTrue(File(uri.path!!).name.startsWith("hybrid_kpm_page_"))
        assertArrayEquals(luma, manager.readHybridKpmPage(uri, 24))
    }

    @Test
    fun `hybrid KPM page of the wrong size reads as null, never padded or truncated`() = runTest {
        val uri = manager.saveHybridKpmPage(mockContext, "hyb_size", ByteArray(24) { 7 })
        assertNull(manager.readHybridKpmPage(uri, 25))
        assertNull(manager.readHybridKpmPage(uri, 23))
        assertNull(manager.readHybridKpmPage(uri, 0))
    }

    @Test
    fun `hybrid KPM delete refuses files it did not write`() = runTest {
        val root = File(tempFilesDir, "projects/hyb_del").also { it.mkdirs() }
        val design = File(root, "design.png").apply { writeBytes(byteArrayOf(1)) }
        manager.deleteHybridKpmPage(mockContext, "hyb_del", Uri.fromFile(design))
        assertTrue(design.exists())
        val page = manager.saveHybridKpmPage(mockContext, "hyb_del", byteArrayOf(1, 2))
        manager.deleteHybridKpmPage(mockContext, "hyb_del", page)
        assertFalse(File(page.path!!).exists())
    }

    @Test
    fun `stale whole-object save keeps the hybrid KPM page`() = runTest {
        val uri = manager.saveHybridKpmPage(mockContext, "hyb_stale", ByteArray(4))
        val relation = List(16) { if (it % 5 == 0) 1f else 0f }
        manager.saveProject(
            mockContext,
            GraffitiProject(
                id = "hyb_stale", name = "Wall",
                hybridKpmPageUri = uri, hybridKpmPageWidthPx = 2, hybridKpmPageHeightPx = 2,
                hybridKpmPageWidthMeters = 1.5f, hybridKpmPageFromArtwork = relation,
            ),
        )
        // A writer holding an old snapshot (no hybrid fields) saves over it.
        manager.saveProject(mockContext, GraffitiProject(id = "hyb_stale", name = "Renamed"))
        val loaded = manager.loadProjectMetadata(mockContext, "hyb_stale")
        assertEquals(uri, loaded?.hybridKpmPageUri)
        assertEquals(2, loaded?.hybridKpmPageWidthPx)
        assertEquals(1.5f, loaded?.hybridKpmPageWidthMeters ?: 0f, 0f)
        assertEquals(relation, loaded?.hybridKpmPageFromArtwork)
    }

    @Test
    fun `stale save carrying a doodle still keeps the hybrid KPM page`() = runTest {
        val uri = manager.saveHybridKpmPage(mockContext, "hyb_fp", ByteArray(4))
        manager.saveProjectExact(
            mockContext,
            GraffitiProject(
                id = "hyb_fp", name = "Wall", hybridKpmPageUri = uri,
                hybridKpmPageWidthPx = 2, hybridKpmPageHeightPx = 2, hybridKpmPageWidthMeters = 1f,
            ),
        )
        // A snapshot taken after the doodle saved but before the page committed.
        val fp = com.hereliesaz.graffitixr.common.model.Doodle(
            keypoints = emptyList(), points3d = emptyList(), descriptorsData = ByteArray(0),
            descriptorsRows = 0, descriptorsCols = 0, descriptorsType = 0,
        )
        manager.saveProject(mockContext, GraffitiProject(id = "hyb_fp", name = "Wall", doodle = fp))
        assertEquals(uri, manager.loadProjectMetadata(mockContext, "hyb_fp")?.hybridKpmPageUri)
    }

    @Test
    fun `import rebases the hybrid KPM page URI`() = runTest {
        val manifest =
            ("""{"id":"hyb_import","name":"Wall","hybridKpmPageUri":"file:///sender/files/projects/hyb_import/""" +
                """hybrid_kpm_page_x.y8.gz","hybridKpmPageWidthPx":2,"hybridKpmPageHeightPx":""" +
                """2,"hybridKpmPageWidthMeters":1.0}""")
                .toByteArray()
        val imported = importZip(zipOf("project.json" to manifest, "hybrid_kpm_page_x.y8.gz" to byteArrayOf(9)))
        assertEquals(
            File(tempFilesDir, "projects/hyb_import/hybrid_kpm_page_x.y8.gz").canonicalFile,
            imported?.hybridKpmPageUri?.path?.let(::File)?.canonicalFile,
        )
    }

    @Test
    fun `import without the hybrid page file drops the page instead of failing`() = runTest {
        val manifest =
            ("""{"id":"hyb_missing","name":"Wall","hybridKpmPageUri":"file:///sender/files/projects/hyb_missing/""" +
                """hybrid_kpm_page_gone.y8.gz","hybridKpmPageWidthPx":2,"hybridKpmPageHeightPx":""" +
                """2,"hybridKpmPageWidthMeters":1.0,"hybridKpmFingerprintKey":[1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]}""")
                .toByteArray()
        val imported = importZip(zipOf("project.json" to manifest))
        assertNotNull(imported)
        assertNull(imported?.hybridKpmPageUri)
        assertEquals(0, imported?.hybridKpmPageWidthPx)
        assertTrue(imported?.hybridKpmDoodleKey?.isEmpty() == true)
    }

    @Test
    fun `hybrid KPM read refuses an absurd manifest size before allocating`() = runTest {
        val uri = manager.saveHybridKpmPage(mockContext, "hyb_huge", ByteArray(4))
        assertNull(manager.readHybridKpmPage(uri, Int.MAX_VALUE))
    }

    @Test
    fun `legacy project has no hybrid KPM page`() = runTest {
        val projectDir = File(tempFilesDir, "projects/pre_hyb").also { it.mkdirs() }
        File(projectDir, "project.json").writeText("""{"id":"pre_hyb","name":"Old"}""")
        val loaded = manager.loadProjectMetadata(mockContext, "pre_hyb")
        assertNull(loaded?.hybridKpmPageUri)
        assertEquals(0, loaded?.hybridKpmPageWidthPx)
        assertTrue(loaded?.hybridKpmPageFromArtwork?.isEmpty() == true)
    }

    @Test
    fun `legacy project without SphereSLAM fields gets safe standalone defaults`() = runTest {
        val projectDir = File(tempFilesDir, "projects/pre_slam").also { it.mkdirs() }
        File(projectDir, "project.json").writeText(
            """{"id":"pre_slam","name":"Old project"}""",
        )

        val loaded = manager.loadProjectMetadata(mockContext, "pre_slam")

        assertNull(loaded?.sphereSlamReferenceUri)
        assertEquals(1f, loaded?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        assertFalse(loaded?.sphereSlamReferencePhysicallyMetric ?: true)
    }

    @Test
    fun `import rebases versioned SphereSLAM reference URI`() = runTest {
        val manifest =
            ("""{"id":"slam_import","name":"Wall","sphereSlamReferenceUri":"file:///sender/files/projects/""" +
                """slam_import/sphereslam_reference_abc.png","sphereSlamReferenceWidthMeters":""" +
                """2.5,"sphereSlamReferencePhysicallyMetric":true}""")
                .toByteArray()
        val imported = importZip(
            zipOf(
                "project.json" to manifest,
                "sphereslam_reference_abc.png" to byteArrayOf(1, 2, 3, 4),
            ),
        )

        val reference = imported?.sphereSlamReferenceUri?.path?.let(::File)
        assertEquals(
            File(tempFilesDir, "projects/slam_import/sphereslam_reference_abc.png").canonicalFile,
            reference?.canonicalFile,
        )
        assertEquals(2.5f, imported?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        assertTrue(imported?.sphereSlamReferencePhysicallyMetric == true)
    }

    @Test
    fun `process death before SphereSLAM metadata commit restores previous reference`() = runTest {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val oldUri = manager.saveSphereSlamReference(mockContext, "slam_crash_before", bitmap)
        manager.saveProject(
            mockContext,
            GraffitiProject(
                id = "slam_crash_before",
                name = "Wall",
                sphereSlamReferenceUri = oldUri,
                sphereSlamReferenceWidthMeters = 1.25f,
                sphereSlamReferencePhysicallyMetric = true,
            ),
        )

        // This write represents the candidate file existing when the process dies before the
        // repository can commit its URI + scale metadata.
        val orphanCandidate =
            manager.saveSphereSlamReference(mockContext, "slam_crash_before", bitmap)

        val restored = manager.loadProjectMetadata(mockContext, "slam_crash_before")
        assertEquals(oldUri, restored?.sphereSlamReferenceUri)
        assertEquals(1.25f, restored?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        assertTrue(File(requireNotNull(oldUri.path)).exists())
        assertTrue(File(requireNotNull(orphanCandidate.path)).exists())
    }

    @Test
    fun `process death after SphereSLAM metadata commit restores new reference even if old file remains`() = runTest {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val oldUri = manager.saveSphereSlamReference(mockContext, "slam_crash_after", bitmap)
        val newUri = manager.saveSphereSlamReference(mockContext, "slam_crash_after", bitmap)
        manager.saveProject(
            mockContext,
            GraffitiProject(
                id = "slam_crash_after",
                name = "Wall",
                sphereSlamReferenceUri = newUri,
                sphereSlamReferenceWidthMeters = 2.75f,
                sphereSlamReferencePhysicallyMetric = true,
            ),
        )

        // Simulate death before best-effort cleanup of oldUri.
        val restored = manager.loadProjectMetadata(mockContext, "slam_crash_after")
        assertEquals(newUri, restored?.sphereSlamReferenceUri)
        assertEquals(2.75f, restored?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        assertTrue(File(requireNotNull(oldUri.path)).exists())
        assertTrue(File(requireNotNull(newUri.path)).exists())
    }

    @Test
    fun `duplicate-id import rebases SphereSLAM reference into newly assigned project id`() = runTest {
        manager.saveProject(
            mockContext,
            GraffitiProject(id = "same_slam", name = "Existing"),
        )
        val manifest =
            ("""{"id":"same_slam","name":"Imported","sphereSlamReferenceUri":"file:///sender/files/projects/""" +
                """same_slam/sphereslam_reference_abc.png","sphereSlamReferenceWidthMeters":""" +
                """2.0,"sphereSlamReferencePhysicallyMetric":true}""")
                .toByteArray()

        val imported = importZip(
            zipOf(
                "project.json" to manifest,
                "sphereslam_reference_abc.png" to byteArrayOf(9, 8, 7),
            ),
        )

        assertNotNull(imported)
        assertTrue(imported!!.id != "same_slam")
        assertEquals(
            File(
                tempFilesDir,
                "projects/${imported.id}/sphereslam_reference_abc.png",
            ).canonicalFile,
            File(requireNotNull(imported.sphereSlamReferenceUri?.path)).canonicalFile,
        )
        assertNull(
            manager.loadProjectMetadata(mockContext, "same_slam")?.sphereSlamReferenceUri,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `spectator transfer rebases SphereSLAM reference into coop project`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val captured = mutableListOf<GraffitiProject>()
            val repo =
                mockk<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>(relaxed = true)
            coEvery { repo.replaceProject(any<GraffitiProject>()) } coAnswers {
                captured += firstArg<GraffitiProject>()
            }
            val provider =
                mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>()
            every { provider.get() } returns repo
            val coopManager = ProjectManager(mockContext, uriProvider, provider)

            val manifest =
                ("""{"id":"host_slam","name":"Host","sphereSlamReferenceUri":"file:///host/files/projects/host_slam/""" +
                    """sphereslam_reference_abc.png","sphereSlamReferenceWidthMeters":""" +
                    """1.75,"sphereSlamReferencePhysicallyMetric":true}""")
                    .toByteArray()

            val loaded = coopManager.loadAsSpectator(
                zipOf(
                    "project.json" to manifest,
                    "sphereslam_reference_abc.png" to byteArrayOf(1, 3, 5, 7),
                ),
            )

            assertTrue(loaded)
            assertEquals(1, captured.size)
            val spectator = captured.single()
            assertEquals("coop_host_slam", spectator.id)
            assertEquals(
                File(
                    tempFilesDir,
                    "projects/coop_host_slam/sphereslam_reference_abc.png",
                ).canonicalFile,
                File(requireNotNull(spectator.sphereSlamReferenceUri?.path)).canonicalFile,
            )
            assertEquals(1.75f, spectator.sphereSlamReferenceWidthMeters, 0f)
            assertTrue(spectator.sphereSlamReferencePhysicallyMetric)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the spectator copy appears with its re-keyed manifest already in place`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            // The default test repository is a relaxed mock whose replaceProject saves NOTHING, so
            // whatever project.json the folder carries came from the staged write, not from a save
            // that lands after the folder is already visible.
            val manifest = """{"id":"host_a","name":"Host","design":{"uri":"file:///host/files/projects/host_a/d.png"}}"""
                .toByteArray()
            assertTrue(manager.loadAsSpectator(zipOf("project.json" to manifest, "d.png" to byteArrayOf(1))))

            val dir = File(tempFilesDir, "projects/coop_host_a")
            val onDisk = File(dir, "project.json").readText()
            assertTrue(onDisk, idField("coop_host_a").containsMatchIn(onDisk) && !idField("host_a").containsMatchIn(onDisk))
            val listed = manager.loadProjectMetadata(mockContext, "coop_host_a")
            assertEquals("coop_host_a", listed?.id)
            assertEquals(
                File(dir, "d.png").canonicalFile,
                File(requireNotNull(listed?.design?.uri?.path)).canonicalFile,
            )
            assertTrue(File(tempFilesDir, "coop_staging").listFiles().isNullOrEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rejoining replaces the spectator copy instead of merging the previous join into it`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            // A real repository so the spectator save goes through the same persistence path as
            // the app (a mock would hide a preserve-merge against the previous join's project.json).
            lateinit var repo: com.hereliesaz.graffitixr.data.repository.ProjectRepositoryImpl
            val provider =
                mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>()
            every { provider.get() } answers { repo }
            val coopManager = ProjectManager(mockContext, uriProvider, provider)
            repo = com.hereliesaz.graffitixr.data.repository.ProjectRepositoryImpl(mockContext, coopManager)

            val firstJoin =
                """{"id":"host_wall","name":"Host","wallWidthMeters":6.5,"design":{"uri":"file:///host/files/projects/host_wall/design_old.png"}}"""
                    .toByteArray()
            assertTrue(
                coopManager.loadAsSpectator(
                    zipOf("project.json" to firstJoin, "design_old.png" to byteArrayOf(1)),
                ),
            )
            val dir = File(tempFilesDir, "projects/coop_host_wall")
            assertTrue(File(dir, "design_old.png").exists())

            // The host has since cleared its wall width and swapped its design file.
            val secondJoin =
                """{"id":"host_wall","name":"Host","design":{"uri":"file:///host/files/projects/host_wall/design_new.png"}}"""
                    .toByteArray()
            assertTrue(
                coopManager.loadAsSpectator(
                    zipOf("project.json" to secondJoin, "design_new.png" to byteArrayOf(2)),
                ),
            )
            assertFalse("previous join's file survived", File(dir, "design_old.png").exists())
            assertTrue(File(dir, "design_new.png").exists())
            val saved = coopManager.loadProjectMetadata(mockContext, "coop_host_wall")
            assertNull("previous join's wall width was resurrected", saved?.wallWidthMeters)
            assertNull(repo.currentProject.value?.wallWidthMeters)

            // A third join referencing a file only the FIRST join had must fail rather than be
            // satisfied by a leftover, and must leave the second join's copy intact.
            val thirdJoin =
                """{"id":"host_wall","name":"Host","design":{"uri":"file:///host/files/projects/host_wall/design_old.png"}}"""
                    .toByteArray()
            assertFalse(coopManager.loadAsSpectator(zipOf("project.json" to thirdJoin)))
            assertTrue(File(dir, "design_new.png").exists())
            assertFalse(
                "staging leftovers",
                File(tempFilesDir, "coop_staging").listFiles()?.isNotEmpty() == true,
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `export leaves out superseded design files but keeps every referenced one`() = runTest {
        val root = File(tempFilesDir, "projects/designs").also { it.mkdirs() }
        File(root, "design_old.png").writeBytes(byteArrayOf(1))
        File(root, "design_live.png").writeBytes(byteArrayOf(2))
        File(root, "design_overlay.png").writeBytes(byteArrayOf(3))
        File(root, "target_1.png").writeBytes(byteArrayOf(4))
        File(root, "project.json").writeText(
            """{"id":"designs","name":"Wall","design":{"uri":"${Uri.fromFile(File(root, "design_live.png"))}"},""" +
                """"overlayImageUri":"${Uri.fromFile(File(root, "design_overlay.png"))}"}""",
        )
        val out = java.io.ByteArrayOutputStream()
        val resolver = mockk<android.content.ContentResolver>()
        every { mockContext.contentResolver } returns resolver
        every { resolver.openOutputStream(any()) } returns out

        assertTrue(manager.exportProjectToUri(mockContext, "designs", Uri.parse("content://test/out.gxr")))

        val names = mutableSetOf<String>()
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zis ->
            while (true) names += (zis.nextEntry ?: break).name
        }
        assertEquals(
            setOf("project.json", "design_live.png", "design_overlay.png", "target_1.png"),
            names,
        )
        // Left out of the archive only; the file itself is untouched (undo may still need it).
        assertTrue(File(root, "design_old.png").exists())
    }

    // --- Zip extraction temp-file cleanup (duplicate entry names) ---

    @Test
    fun `import deletes the superseded temp file on duplicate entry names`() = runTest {
        // Both entries strip (first path segment removed) to the same relative name "dup.png" — the
        // LATER entry must win, and the EARLIER entry's temp file must not leak into the cache dir.
        val zip = zipOf(
            "project.json" to projectJson("dup_project"),
            "a/dup.png" to byteArrayOf(1, 1, 1),
            "b/dup.png" to byteArrayOf(2, 2, 2, 2),
        )

        val result = importZip(zip)

        assertEquals("dup_project", result?.id)
        val destFile = File(tempFilesDir, "projects/dup_project/dup.png")
        assertTrue(destFile.exists())
        assertArrayEquals(byteArrayOf(2, 2, 2, 2), destFile.readBytes())

        val cacheDir = File(tempFilesDir, "cache")
        val leftoverTempFiles = cacheDir.listFiles { f -> f.name.startsWith("gxr_") } ?: emptyArray()
        assertTrue(
            "cache dir must not accumulate a leaked temp file from the superseded duplicate: " +
                leftoverTempFiles.joinToString { it.name },
            leftoverTempFiles.isEmpty(),
        )
    }


    @Test
    fun `loadProjectMetadata repairs a manifest whose id differs from a valid folder name`() = runTest {
        val projectDir = File(tempFilesDir, "projects/folder_name").also { it.mkdirs() }
        File(projectDir, "design.png").writeBytes(byteArrayOf(1))
        File(projectDir, "project.json").writeText(
            """{"id":"other_id","name":"Mismatched","design":{"uri":"file:///data/files/projects/other_id/design.png"},""" +
                """"thumbnailUri":"file:///data/files/projects/folder_name/thumb.png"}""",
        )

        val repaired = manager.loadProjectMetadata(mockContext, "folder_name")

        assertNotNull("a mis-keyed folder must not be orphaned", repaired)
        assertEquals("folder_name", repaired!!.id)
        assertEquals("Mismatched", repaired.name)
        // Id-derived paths follow the folder; references that already named it are untouched.
        assertEquals("file:///data/files/projects/folder_name/design.png", repaired.design?.uri.toString())
        assertEquals("file:///data/files/projects/folder_name/thumb.png", repaired.thumbnailUri.toString())
        // The fix is persisted, atomically (no temp file left behind), so it is a one-time repair.
        val onDisk = File(projectDir, "project.json").readText()
        assertTrue(onDisk, idField("folder_name").containsMatchIn(onDisk) && "other_id" !in onDisk)
        assertTrue(projectDir.listFiles()!!.none { it.name.endsWith(".tmp") })
        assertEquals("folder_name", manager.loadProjectMetadata(mockContext, "folder_name")?.id)
        // It is listed, openable and deletable under the one id.
        assertTrue("folder_name" in manager.getProjectList(mockContext))
        manager.deleteProject(mockContext, "folder_name")
        assertFalse(projectDir.exists())
    }

    @Test
    fun `loadProjectMetadata still refuses a mismatched manifest in a folder that is not a valid project id`() = runTest {
        val projectDir = File(tempFilesDir, "projects/not a valid id").also { it.mkdirs() }
        val manifest = """{"id":"other_id","name":"Mismatched"}"""
        File(projectDir, "project.json").writeText(manifest)
        assertNull(manager.loadProjectMetadata(mockContext, "not a valid id"))
        assertEquals("the refused manifest must be left untouched", manifest, File(projectDir, "project.json").readText())
    }

    @Test
    fun `import stages outside projects and leaves no staging or foreign manifest behind`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "taken", name = "Current work"))
        val imported = importZip(zipOf("project.json" to projectJson("taken"), "design.png" to byteArrayOf(1)))
        assertNotNull(imported)
        // Only the existing project and the re-keyed import are library entries, and each folder's
        // manifest carries its own folder's id (never the archive's).
        assertEquals(setOf("taken", imported!!.id), manager.getProjectList(mockContext).toSet())
        assertEquals(imported.id, manager.loadProjectMetadata(mockContext, imported.id)?.id)
        val staging = File(tempFilesDir, "import_staging")
        assertTrue(staging.listFiles().isNullOrEmpty())
    }

    @Test
    fun `a failed import creates no project folder`() = runTest {
        val manifest = """{"id":"broken","name":"Wall","design":{"uri":"file:///sender/files/projects/broken/gone.png"}}""".toByteArray()
        assertNull(importZip(zipOf("project.json" to manifest)))
        assertFalse(File(tempFilesDir, "projects/broken").exists())
        assertTrue(manager.getProjectList(mockContext).isEmpty())
        assertTrue(File(tempFilesDir, "import_staging").listFiles().isNullOrEmpty())
    }

    @Test
    fun `import free-space check is sized from the expanded bytes, not the archive length`() {
        val mb = 1024L * 1024
        // Unknown size: only the 64 MB floor applies.
        assertTrue(manager.hasRoomToImport(-1L, freeBytes = 64 * mb))
        assertFalse(manager.hasRoomToImport(-1L, freeBytes = 63 * mb))
        // 100 MB of content needs the floor plus two copies = 264 MB.
        assertTrue(manager.hasRoomToImport(100 * mb, freeBytes = 264 * mb))
        assertFalse("a small download that inflates to 100 MB passed on its compressed size",
            manager.hasRoomToImport(100 * mb, freeBytes = 200 * mb))
        // Past the import cap is refused no matter how much room there is.
        assertFalse(manager.hasRoomToImport(2049 * mb, freeBytes = Long.MAX_VALUE))
        // The cap itself is allowed with enough room (two copies, never more than 2x the cap).
        assertTrue(manager.hasRoomToImport(2048 * mb, freeBytes = 4096 * mb))
        assertFalse(manager.hasRoomToImport(2048 * mb, freeBytes = 4095 * mb))
    }

    @Test
    fun `a small highly compressible archive is measured by what it expands to`() = runTest {
        val big = ByteArray(2 * 1024 * 1024) // zeros: ~2 KB deflated
        val zip = zipOf("project.json" to projectJson("zeros"), "pad.bin" to big)
        assertTrue("fixture must be much smaller than its content", zip.size < big.size / 100)
        val sizeFn = ProjectManager::class.java.getDeclaredMethod("expandedArchiveSize", Uri::class.java)
        sizeFn.isAccessible = true
        val mockResolver = mockk<android.content.ContentResolver>()
        every { mockContext.contentResolver } returns mockResolver
        every { mockResolver.openInputStream(any()) } answers { zip.inputStream() }
        val expanded = sizeFn.invoke(manager, Uri.parse("content://test/z.gxr")) as Long
        assertEquals(big.size + projectJson("zeros").size.toLong(), expanded)
        // And the import itself still goes through (the stream is opened afresh for extraction).
        assertNotNull(importZip(zip))
    }

    @Test
    fun `import free-space check passes for a small or unknown archive size`() {
        assertTrue(manager.hasRoomToImport(-1L))
        assertTrue(manager.hasRoomToImport(1024L))
    }

    @Test
    fun `stale whole-object save keeps the wall normal and the capture environment`() = runTest {
        val env = CaptureEnvironment(location = LocationFix(latitude = 1.0, longitude = 2.0))
        manager.saveProjectExact(
            mockContext,
            GraffitiProject(
                id = "env_stale", name = "Wall", doodle = doodle(2),
                doodleWallNormalEnu = listOf(0f, 1f, 0f), captureEnvironment = env,
            ),
        )
        manager.saveProject(mockContext, GraffitiProject(id = "env_stale", name = "Renamed"))
        val loaded = manager.loadProjectMetadata(mockContext, "env_stale")
        assertEquals(listOf(0f, 1f, 0f), loaded?.doodleWallNormalEnu)
        assertEquals(1.0, loaded?.captureEnvironment?.location?.latitude ?: 0.0, 0.0)
    }

    @Test
    fun `thumbnail and target writes install atomically and leave no temp files`() = runTest {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val saved = manager.saveProject(
            mockContext,
            GraffitiProject(id = "png_atomic", name = "Wall"),
            doodleImages = listOf(bitmap),
            thumbnail = bitmap,
        )
        val root = File(tempFilesDir, "projects/png_atomic")
        assertTrue(File(root, "thumbnail.png").isFile)
        assertEquals(1, saved.doodleImageUris.size)
        assertTrue(File(requireNotNull(saved.doodleImageUris[0].path)).isFile)
        assertTrue(root.listFiles { f -> f.name.endsWith(".tmp") }.isNullOrEmpty())
    }


    @Test
    fun `deleteUnreferencedDesignFiles removes only old unreferenced design files`() = runTest {
        val root = File(tempFilesDir, "projects/gc").also { it.mkdirs() }
        File(root, "project.json").writeText("""{"id":"gc","name":"Wall","design":{"uri":"file:///x/projects/gc/design_live.png"}}""")
        val live = File(root, "design_live.png").apply { writeBytes(byteArrayOf(1)) }
        val old = File(root, "design_old.png").apply { writeBytes(byteArrayOf(2)); setLastModified(1_000L) }
        val fresh = File(root, "design_fresh.png").apply { writeBytes(byteArrayOf(3)) }
        val other = File(root, "target_1.png").apply { writeBytes(byteArrayOf(4)); setLastModified(1_000L) }

        val deleted = manager.deleteUnreferencedDesignFiles(mockContext, "gc", modifiedBeforeMs = 10_000L)

        assertEquals(1, deleted)
        assertFalse(old.exists())
        assertTrue("referenced design must stay", live.exists())
        assertTrue("a file newer than the session start may be an import in flight", fresh.exists())
        assertTrue("only design_* files are candidates", other.exists())
    }


    /** Exports [projectId] and returns the archive's entries, or null when export refuses. */
    private fun exportEntries(projectId: String): Map<String, String>? {
        val out = java.io.ByteArrayOutputStream()
        val resolver = mockk<android.content.ContentResolver>()
        every { mockContext.contentResolver } returns resolver
        every { resolver.openOutputStream(any()) } returns out
        if (!manager.exportProjectToUri(mockContext, projectId, Uri.parse("content://test/out.gxr"))) return null
        return entriesOf(out.toByteArray())
    }

    private fun entriesOf(zip: ByteArray): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        java.util.zip.ZipInputStream(zip.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes().decodeToString()
            }
        }
        return entries
    }

    private fun locatedProject(id: String) = GraffitiProject(
        id = id,
        name = "Wall",
        gpsData = com.hereliesaz.graffitixr.common.model.GpsData(29.95, -90.07, 2.0, 5f, 1L),
        captureEnvironment = CaptureEnvironment(location = LocationFix(29.95, -90.07)),
    )

    @Test
    fun `export and the Link snapshot carry neither a location nor a leftover temp manifest`() = runTest {
        manager.saveProject(mockContext, locatedProject("private"))
        val root = File(tempFilesDir, "projects/private")
        File(root, "project.json.123.tmp").writeText(File(root, "project.json").readText())

        val exported = requireNotNull(exportEntries("private"))

        val repository = mockk<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>(relaxed = true)
        every { repository.currentProject } returns
            kotlinx.coroutines.flow.MutableStateFlow<GraffitiProject?>(GraffitiProject(id = "private"))
        val provider = mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>()
        every { provider.get() } returns repository
        val linked = entriesOf(ProjectManager(mockContext, uriProvider, provider).serializeCurrentProject())

        for (entries in listOf(exported, linked)) {
            assertEquals(setOf("project.json"), entries.keys)
            assertFalse("29.95" in entries.getValue("project.json"))
        }
    }

    @Test
    fun `export leaves out a removed wall photo`() = runTest {
        val root = File(tempFilesDir, "projects/walls").also { it.mkdirs() }
        File(root, "bg_removed.png").writeBytes(byteArrayOf(1))
        File(root, "bg_current.png").writeBytes(byteArrayOf(2))
        manager.saveProject(
            mockContext,
            GraffitiProject(id = "walls", backgroundImageUri = Uri.fromFile(File(root, "bg_current.png"))),
        )

        assertEquals(setOf("project.json", "bg_current.png"), exportEntries("walls")?.keys)
    }

    @Test
    fun `export refuses a project whose design file is missing`() = runTest {
        manager.saveProject(
            mockContext,
            GraffitiProject(
                id = "hollow",
                design = com.hereliesaz.graffitixr.common.model.OverlayLayer(
                    uri = Uri.parse("file:///x/projects/hollow/design_gone.png"),
                ),
            ),
        )
        assertNull(exportEntries("hollow"))
    }

    @Test
    fun `import drops a missing thumbnail instead of rejecting the project`() = runTest {
        val manifest = ("""{"id":"thumbless","name":"Wall",""" +
            """"thumbnailUri":"file:///sender/files/projects/thumbless/thumbnail.png"}""").toByteArray()
        val imported = importZip(zipOf("project.json" to manifest))
        assertNotNull(imported)
        assertNull(imported!!.thumbnailUri)
    }

    @Test
    fun `import refuses an archive with too many entries`() = runTest {
        val entries = listOf("project.json" to projectJson("many")) +
            (0 until 10_000).map { "f$it" to ByteArray(0) }
        assertNull(importZip(zipOf(*entries.toTypedArray())))
        assertFalse(File(tempFilesDir, "projects/many").exists())
    }

    @Test
    fun `listing sweeps staging left by a killed import, not one in flight`() {
        val stale = File(tempFilesDir, "import_staging/dead").apply { mkdirs(); setLastModified(1_000L) }
        val live = File(tempFilesDir, "coop_staging/live").apply { mkdirs() }
        live.setLastModified(System.currentTimeMillis() + 60_000)

        manager.getProjectList(mockContext)

        assertFalse(stale.exists())
        assertTrue(live.exists())
    }

    /** The manifest is pretty-printed (`"id": "x"`), so match the field, not an exact substring. */
    private fun idField(id: String) = Regex("\"id\"\\s*:\\s*\"" + Regex.escape(id) + "\"")

    // ── Regressions from the editor / data / Link audit ──────────────────────────────────────

    @Test
    fun `one bad tracking value costs that value, not the mural`() = runTest {
        val dir = File(tempFilesDir, "projects/p").also { it.mkdirs() }
        // A page number of zero throws in the atlas page's init block.
        val raw = """{"id":"p","name":"Mural","design":{"uri":"file:///x/projects/p/d.png"},""" +
            """"wallWidthMeters":3.0,"sphereSlamAtlasPages":[{"pageNo":0,"referenceUri":"file:///a.png",""" +
            """"widthMeters":1.0,"transform":[]}]}"""
        File(dir, "project.json").writeText(raw)

        val loaded = requireNotNull(manager.loadProjectMetadata(mockContext, "p"))

        assertTrue(!loaded.isDamaged)
        assertEquals("Mural", loaded.name)
        assertEquals("/x/projects/p/d.png", loaded.design?.uri?.path)
        assertTrue(loaded.sphereSlamAtlasPages.isEmpty())
        assertEquals("the original is kept", raw, File(dir, "project.json.damaged").readText())
        // And it can be saved again rather than being refused.
        manager.saveProject(mockContext, loaded.copy(name = "Renamed"))
        assertEquals("Renamed", manager.loadProjectMetadata(mockContext, "p")?.name)
    }

    @Test
    fun `an unreadable manifest falls back to the previous one`() = runTest {
        manager.saveProject(mockContext, GraffitiProject(id = "p", name = "First"))
        manager.saveProject(mockContext, GraffitiProject(id = "p", name = "Second"))
        File(tempFilesDir, "projects/p/project.json").writeText("{ truncated")

        assertEquals("First", manager.loadProjectMetadata(mockContext, "p")?.name)
    }

    @Test
    fun `a damaged project's files can still be saved out, without its location`() = runTest {
        val dir = File(tempFilesDir, "projects/p").also { it.mkdirs() }
        File(dir, "project.json").writeText("""{"id":"p","design":5,"gpsData":{"latitude":1.5}}""")
        File(dir, "design_a.png").writeBytes(byteArrayOf(1, 2))
        val out = File(tempFilesDir, "out.zip")
        val resolver = mockk<android.content.ContentResolver>()
        every { resolver.openOutputStream(any()) } answers { out.outputStream() }
        every { mockContext.contentResolver } returns resolver

        assertTrue(manager.exportDamagedProjectToUri(mockContext, "p", android.net.Uri.fromFile(out)))

        val entries = java.util.zip.ZipInputStream(out.inputStream()).use { zis ->
            generateSequence { zis.nextEntry }.associate { it.name to zis.readBytes() }
        }
        assertEquals(setOf("design_a.png", "project.json"), entries.keys)
        assertTrue("gpsData" !in String(entries.getValue("project.json")))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rejoining keeps an edited shared copy as a project of its own`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val published = mutableListOf<GraffitiProject>()
            val repo = mockk<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>(relaxed = true)
            coEvery { repo.replaceProject(any<GraffitiProject>()) } coAnswers { published += firstArg<GraffitiProject>() }
            val provider =
                mockk<javax.inject.Provider<com.hereliesaz.graffitixr.domain.repository.ProjectRepository>>()
            every { provider.get() } returns repo
            val coopManager = ProjectManager(mockContext, uriProvider, provider)
            val manifest = """{"id":"h","name":"Host","design":{"uri":"file:///host/files/projects/h/d.png"}}"""
            val bulk = zipOf("project.json" to manifest.toByteArray(), "d.png" to byteArrayOf(1))

            assertTrue(coopManager.loadAsSpectator(bulk))
            assertTrue(coopManager.loadAsSpectator(bulk))
            val projects = File(tempFilesDir, "projects")
            assertEquals("an untouched copy is just replaced", listOf("coop_h"), projects.list()?.toList())
            assertTrue("every bulk is a new snapshot", published[0].snapshotId != published[1].snapshotId)

            coopManager.markSharedCopyEdited(mockContext, "coop_h")
            assertTrue(coopManager.loadAsSpectator(bulk))

            val kept = projects.list()!!.single { it != "coop_h" }
            val project = requireNotNull(coopManager.loadProjectMetadata(mockContext, kept))
            assertTrue(project.keptSharedCopy)
            assertEquals(
                File(projects, "$kept/d.png").canonicalFile,
                File(requireNotNull(project.design?.uri?.path)).canonicalFile,
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `project path APIs reject traversal ids`() = runTest {
        val outside = File(tempFilesDir, "outside").apply {
            mkdirs()
            File(this, "keep.txt").writeText("keep")
        }
        val bitmap = mockk<Bitmap>(relaxed = true)
        val unsafe = "../outside"

        suspend fun rejected(block: suspend () -> Unit) {
            try {
                block()
                org.junit.Assert.fail("Expected unsafe project id to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected before any path is created or removed.
            }
        }

        rejected { manager.saveProject(mockContext, GraffitiProject(id = unsafe)) }
        rejected { manager.deleteProject(mockContext, unsafe) }
        rejected { manager.appendDoodleImage(mockContext, unsafe, emptyList(), bitmap) }
        assertEquals("keep", File(outside, "keep.txt").readText())
    }

    @Test
    fun `target image cleanup never deletes files outside project folders`() = runTest {
        val outside = File(tempFilesDir, "outside.png").apply { writeBytes(byteArrayOf(1)) }
        val projectDir = File(tempFilesDir, "projects/owned").apply { mkdirs() }
        val owned = File(projectDir, "target_owned.png").apply { writeBytes(byteArrayOf(2)) }

        manager.deleteDoodleImages(listOf(Uri.fromFile(outside), Uri.fromFile(owned)))

        assertTrue(outside.exists())
        assertFalse(owned.exists())
    }

}
